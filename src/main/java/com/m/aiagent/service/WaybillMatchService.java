package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.MatchResult;
import com.m.aiagent.model.Waybill;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * 运单比对服务：将两条运单序列化为 JSON 交给 LLM，
 * 按系统提示词中的规则比对，并把模型输出直接映射为结构化结果。
 */
@Service
public class WaybillMatchService {

    private static final String USER_TEMPLATE = """
            请比对以下两条运单，判断是否为同一运单。

            【公司运单】
            {companyWaybill}

            【客户运单】
            {customerWaybill}
            """;

    private static final String STREAM_FORMAT_SUFFIX = "\n{format}\n";

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;

    public WaybillMatchService(ChatClient waybillMatchChatClient, ObjectMapper objectMapper) {
        this.chatClient = waybillMatchChatClient;
        this.objectMapper = objectMapper;
    }

    public MatchResult match(Waybill companyWaybill, Waybill customerWaybill) {
        String companyJson = toJson(companyWaybill);
        String customerJson = toJson(customerWaybill);
        try {
            return chatClient.prompt()
                    .user(u -> u.text(USER_TEMPLATE)
                            .param("companyWaybill", companyJson)
                            .param("customerWaybill", customerJson))
                    .call()
                    .entity(MatchResult.class);
        } catch (Exception e) {
            throw new WaybillMatchException("运单比对失败：" + e.getMessage(), e);
        }
    }

    /**
     * 流式比对：delta 事件逐段推送模型输出，结束后解析完整 JSON 推送 result 事件，
     * 异常时推送 error 事件。
     */
    public Flux<ServerSentEvent<String>> matchStream(Waybill companyWaybill, Waybill customerWaybill) {
        String companyJson = toJson(companyWaybill);
        String customerJson = toJson(customerWaybill);
        BeanOutputConverter<MatchResult> converter = new BeanOutputConverter<>(MatchResult.class);
        StringBuilder buffer = new StringBuilder();
        return chatClient.prompt()
                .user(u -> u.text(USER_TEMPLATE + STREAM_FORMAT_SUFFIX)
                        .param("companyWaybill", companyJson)
                        .param("customerWaybill", customerJson)
                        .param("format", converter.getFormat()))
                .stream()
                .content()
                .map(chunk -> {
                    buffer.append(chunk);
                    return SseEvents.of("delta", chunk);
                })
                .concatWith(Flux.defer(() -> {
                    MatchResult result = converter.convert(buffer.toString());
                    return Flux.just(SseEvents.of("result", toJsonResult(result)));
                }))
                .onErrorResume(e -> Flux.just(SseEvents.of("error", "运单比对失败：" + e.getMessage())));
    }

    private String toJsonResult(MatchResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("比对结果序列化失败", e);
        }
    }

    private String toJson(Waybill waybill) {
        try {
            return objectMapper.writeValueAsString(waybill);
        } catch (JsonProcessingException e) {
            throw new WaybillMatchException("运单序列化失败", e);
        }
    }
}