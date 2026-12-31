package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.Map;

/**
 * 路由 Agent 对话服务：Tool Calling 串联核验/识别/比对/规则检索工具。
 * SSE 事件：delta（回答文本片段）/ tool（工具调用通知）/ result（完整回答 JSON）/ error。
 * 工具事件经每请求 sink 与回答流合并；会话图片在流结束时清理。
 */
@Service
public class RouterService {

    private final ChatClient chatClient;
    private final ReceiptVerifyService verifyService;
    private final ReceiptExtractService extractService;
    private final WaybillMatchService matchService;
    private final KnowledgeService knowledgeService;
    private final WikiService wikiService;
    private final ChatImageStore imageStore;
    private final ObjectMapper objectMapper;

    public RouterService(ChatClient routerChatClient, ReceiptVerifyService verifyService,
                         ReceiptExtractService extractService, WaybillMatchService matchService,
                         KnowledgeService knowledgeService, WikiService wikiService,
                         ChatImageStore imageStore, ObjectMapper objectMapper) {
        this.chatClient = routerChatClient;
        this.verifyService = verifyService;
        this.extractService = extractService;
        this.matchService = matchService;
        this.knowledgeService = knowledgeService;
        this.wikiService = wikiService;
        this.imageStore = imageStore;
        this.objectMapper = objectMapper;
    }

    public Flux<ServerSentEvent<String>> chat(String message, String customerId,
                                              String imageRef, String imageFileName) {
        Sinks.Many<String> toolSink = Sinks.many().unicast().onBackpressureBuffer();
        AgentTools tools = new AgentTools(verifyService, extractService, matchService,
                knowledgeService, wikiService, imageStore, objectMapper, toolSink::tryEmitNext);
        StringBuilder buffer = new StringBuilder();
        Flux<ServerSentEvent<String>> main = chatClient.prompt()
                .tools(tools)
                .user(userText(message, customerId, imageRef, imageFileName))
                .stream()
                .content()
                .map(chunk -> {
                    buffer.append(chunk);
                    return SseEvents.of("delta", chunk);
                })
                .concatWith(Flux.defer(() -> {
                    // 回答流结束即关闭工具事件流，merge 才能完成
                    toolSink.tryEmitComplete();
                    return Flux.just(SseEvents.of("result", answerJson(buffer.toString())));
                }));
        return Flux.merge(main, toolSink.asFlux().map(name -> SseEvents.of("tool", name)))
                .onErrorResume(e -> Flux.just(SseEvents.of("error", "路由对话失败：" + e.getMessage())))
                .doFinally(signal -> imageStore.remove(imageRef));
    }

    private static String userText(String message, String customerId, String imageRef, String imageFileName) {
        String customer = customerId == null || customerId.isBlank() ? "未指定" : customerId;
        String image = imageRef == null ? "无" : imageRef + "（" + imageFileName + "）";
        return "会话上下文：客户ID=" + customer + "；图片引用=" + image + "\n用户消息：" + message;
    }

    private String answerJson(String answer) {
        try {
            return objectMapper.writeValueAsString(Map.of("answer", answer));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("回答序列化失败", e);
        }
    }
}