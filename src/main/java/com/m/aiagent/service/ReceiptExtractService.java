package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptExtractResult;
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
 * 回单号识别服务：客户样例图在前、待识别图在最后，
 * 借助样例定位回单号标签与位置，提取回单号与关键字段。
 */
@Service
public class ReceiptExtractService {

    private static final String USER_TEMPLATE = """
            客户「{customerId}」的回单样例共 {sampleCount} 张，按顺序对应前 {sampleCount} 张图片。
            最后一张图片是待识别图片。请从待识别图片中提取回单号与关键字段。

            【客户专属规则】
            {customerRules}
            """;

    private static final String STREAM_FORMAT_SUFFIX = "\n{format}\n";

    private final ChatClient chatClient;
    private final ReceiptSampleStore sampleStore;
    private final KnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;

    public ReceiptExtractService(ChatClient receiptExtractChatClient, ReceiptSampleStore sampleStore,
                                 KnowledgeService knowledgeService, ObjectMapper objectMapper) {
        this.chatClient = receiptExtractChatClient;
        this.sampleStore = sampleStore;
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
    }

    public ReceiptExtractResult extract(String customerId, String fileName, byte[] imageData) {
        List<ReceiptSampleStore.Sample> samples = requireSamples(customerId);
        checkImage(imageData);
        try {
            return chatClient.prompt()
                    .user(u -> fillUser(u, customerId, samples, fileName, imageData, null))
                    .call()
                    .entity(ReceiptExtractResult.class);
        } catch (Exception e) {
            throw new ReceiptExtractException("回单号识别失败：" + e.getMessage(), e);
        }
    }

    /**
     * 流式识别：delta 事件逐段推送模型输出，结束后解析完整 JSON 推送 result 事件，
     * 异常时推送 error 事件。
     */
    public Flux<ServerSentEvent<String>> extractStream(String customerId, String fileName, byte[] imageData) {
        List<ReceiptSampleStore.Sample> samples = requireSamples(customerId);
        checkImage(imageData);
        BeanOutputConverter<ReceiptExtractResult> converter = new BeanOutputConverter<>(ReceiptExtractResult.class);
        StringBuilder buffer = new StringBuilder();
        return chatClient.prompt()
                .user(u -> fillUser(u, customerId, samples, fileName, imageData, converter.getFormat()))
                .stream()
                .content()
                .map(chunk -> {
                    buffer.append(chunk);
                    return SseEvents.of("delta", chunk);
                })
                .concatWith(Flux.defer(() -> {
                    ReceiptExtractResult result = converter.convert(buffer.toString());
                    return Flux.just(SseEvents.of("result", toJsonResult(result)));
                }))
                .onErrorResume(e -> Flux.just(SseEvents.of("error", "回单号识别失败：" + e.getMessage())));
    }

    private void fillUser(ChatClient.PromptUserSpec u, String customerId,
                          List<ReceiptSampleStore.Sample> samples, String fileName, byte[] imageData,
                          String format) {
        String rules = knowledgeService.retrieveRules(customerId, "回单号 格式 标签 位置 编号规则");
        u.text(format == null ? USER_TEMPLATE : USER_TEMPLATE + STREAM_FORMAT_SUFFIX)
                .param("customerId", customerId)
                .param("sampleCount", samples.size())
                .param("customerRules", rules.isEmpty() ? "（无）" : rules);
        if (format != null) {
            u.param("format", format);
        }
        for (ReceiptSampleStore.Sample sample : samples) {
            u.media(ReceiptSampleStore.mimeTypeOf(sample.fileName()),
                    new ByteArrayResource(sample.data()));
        }
        u.media(ReceiptSampleStore.mimeTypeOf(fileName), new ByteArrayResource(imageData));
    }

    private List<ReceiptSampleStore.Sample> requireSamples(String customerId) {
        List<ReceiptSampleStore.Sample> samples = sampleStore.getSamples(customerId);
        if (samples.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "客户 " + customerId + " 没有回单样例，请先上传样例图片");
        }
        return samples;
    }

    private static void checkImage(byte[] imageData) {
        if (imageData == null || imageData.length == 0) {
            throw new IllegalArgumentException("待识别图片内容为空");
        }
    }

    private String toJsonResult(ReceiptExtractResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("识别结果序列化失败", e);
        }
    }
}