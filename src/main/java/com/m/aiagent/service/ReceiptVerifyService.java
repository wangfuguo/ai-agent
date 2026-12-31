package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptVerifyResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 回单核验服务：把客户样例图与待核验图一起发给视觉模型，
 * 样例在前、待核验图在最后，模型输出直接映射为结构化结果。
 */
@Service
public class ReceiptVerifyService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptVerifyService.class);

    private static final String USER_TEMPLATE = """
            客户「{customerId}」的回单样例共 {sampleCount} 张，按顺序对应前 {sampleCount} 张图片。
            最后一张图片是待核验图片。请判断待核验图片是否为该客户的回单。

            【客户专属规则】
            {customerRules}
            """;

    private static final String STREAM_FORMAT_SUFFIX = "\n{format}\n";

    private final ChatClient chatClient;
    private final ReceiptSampleStore sampleStore;
    private final KnowledgeService knowledgeService;
    private final WikiService wikiService;
    private final ObjectMapper objectMapper;

    public ReceiptVerifyService(ChatClient receiptVerifyChatClient, ReceiptSampleStore sampleStore,
                                KnowledgeService knowledgeService, WikiService wikiService,
                                ObjectMapper objectMapper) {
        this.chatClient = receiptVerifyChatClient;
        this.sampleStore = sampleStore;
        this.knowledgeService = knowledgeService;
        this.wikiService = wikiService;
        this.objectMapper = objectMapper;
    }

    public ReceiptVerifyResult verify(String customerId, String fileName, byte[] imageData) {
        List<ReceiptSampleStore.Sample> samples = requireSamples(customerId);
        if (imageData == null || imageData.length == 0) {
            throw new IllegalArgumentException("待核验图片内容为空");
        }
        try {
            String rules = customerRules(customerId);
            ReceiptVerifyResult result = chatClient.prompt()
                    .user(u -> {
                        u.text(USER_TEMPLATE)
                                .param("customerId", customerId)
                                .param("sampleCount", samples.size())
                                .param("customerRules", rules);
                        for (ReceiptSampleStore.Sample sample : samples) {
                            u.media(ReceiptSampleStore.mimeTypeOf(sample.fileName()),
                                    new ByteArrayResource(sample.data()));
                        }
                        u.media(ReceiptSampleStore.mimeTypeOf(fileName), new ByteArrayResource(imageData));
                    })
                    .call()
                    .entity(ReceiptVerifyResult.class);
            writeBackObservation(customerId, fileName, result);
            return result;
        } catch (Exception e) {
            throw new ReceiptVerifyException("回单核验失败：" + e.getMessage(), e);
        }
    }

    /**
     * 流式核验：delta 事件逐段推送模型输出，结束后解析完整 JSON 推送 result 事件，
     * 异常时推送 error 事件。
     */
    public Flux<ServerSentEvent<String>> verifyStream(String customerId, String fileName, byte[] imageData) {
        List<ReceiptSampleStore.Sample> samples = requireSamples(customerId);
        if (imageData == null || imageData.length == 0) {
            throw new IllegalArgumentException("待核验图片内容为空");
        }
        BeanOutputConverter<ReceiptVerifyResult> converter = new BeanOutputConverter<>(ReceiptVerifyResult.class);
        StringBuilder buffer = new StringBuilder();
        String rules = customerRules(customerId);
        return chatClient.prompt()
                .user(u -> {
                    u.text(USER_TEMPLATE + STREAM_FORMAT_SUFFIX)
                            .param("customerId", customerId)
                            .param("sampleCount", samples.size())
                            .param("customerRules", rules)
                            .param("format", converter.getFormat());
                    for (ReceiptSampleStore.Sample sample : samples) {
                        u.media(ReceiptSampleStore.mimeTypeOf(sample.fileName()),
                                new ByteArrayResource(sample.data()));
                    }
                    u.media(ReceiptSampleStore.mimeTypeOf(fileName), new ByteArrayResource(imageData));
                })
                .stream()
                .content()
                .map(chunk -> {
                    buffer.append(chunk);
                    return SseEvents.of("delta", chunk);
                })
                .concatWith(Flux.defer(() -> {
                    ReceiptVerifyResult result = converter.convert(buffer.toString());
                    writeBackObservation(customerId, fileName, result);
                    return Flux.just(SseEvents.of("result", toJsonResult(result)));
                }))
                .onErrorResume(e -> Flux.just(SseEvents.of("error", "回单核验失败：" + e.getMessage())));
    }

    /** 结论回写 Wiki 观察记录（知识闭环第一步）；失败仅告警，不阻断核验主流程 */
    private void writeBackObservation(String customerId, String fileName, ReceiptVerifyResult result) {
        if (result == null) {
            return;
        }
        try {
            wikiService.recordObservation(customerId, fileName, result);
        } catch (Exception e) {
            log.warn("核验结论回写观察记录失败，跳过: {}", e.getMessage());
        }
    }

    private String customerRules(String customerId) {
        String rules = knowledgeService.retrieveRules(customerId, "回单核验 版式 抬头 印章 表格 特征");
        return rules.isEmpty() ? "（无）" : rules;
    }

    private List<ReceiptSampleStore.Sample> requireSamples(String customerId) {
        List<ReceiptSampleStore.Sample> samples = sampleStore.getSamples(customerId);
        if (samples.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "客户 " + customerId + " 没有回单样例，请先上传样例图片");
        }
        return samples;
    }

    private String toJsonResult(ReceiptVerifyResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("核验结果序列化失败", e);
        }
    }
}