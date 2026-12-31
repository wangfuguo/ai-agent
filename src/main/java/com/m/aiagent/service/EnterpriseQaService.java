package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.KnowledgeHit;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 企业知识库问答服务：每轮先全库检索 topK 知识块，编号拼入当前轮提示词后流式回答。
 * SSE 事件：sources（命中来源 JSON）/ delta（回答片段）/ result（完整回答+来源）/ error。
 * 多轮记忆与上下文压缩由 SessionAdvisors 接管（按 conversationId 隔离）：
 * 知识块作为独立消息只进 prompt 不落库，会话只存原始问答，避免历史膨胀。
 */
@Service
public class EnterpriseQaService {

    private final ChatClient chatClient;
    private final EnterpriseKnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;

    public EnterpriseQaService(ChatClient enterpriseQaChatClient, EnterpriseKnowledgeService knowledgeService,
                               ObjectMapper objectMapper) {
        this.chatClient = enterpriseQaChatClient;
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
    }

    public Flux<ServerSentEvent<String>> chat(String message, String conversationId) {
        List<KnowledgeHit> hits = knowledgeService.search(message);
        List<Map<String, Object>> sources = sources(hits);
        StringBuilder buffer = new StringBuilder();
        // 知识块是末尾 user 消息之前的独立消息：advisor 只持久化末尾的原始问题，
        // 历史读取/回答落库/超限压缩均由 SessionAdvisors 完成
        Flux<ServerSentEvent<String>> answer = chatClient.prompt()
                .messages(new UserMessage(knowledgeText(hits)))
                .user(message)
                .advisors(SessionAdvisors.session(conversationId))
                .stream()
                .content()
                .map(chunk -> {
                    buffer.append(chunk);
                    return SseEvents.of("delta", chunk);
                })
                .concatWith(Flux.defer(() -> Flux.just(SseEvents.of("result", toJson(Map.of(
                        "answer", buffer.toString(), "sources", sources))))));
        return Flux.concat(Flux.just(SseEvents.of("sources", toJson(sources))), answer)
                .onErrorResume(e -> Flux.just(SseEvents.of("error", "知识库问答失败：" + e.getMessage())));
    }

    /** 编号 -> 来源映射，编号与提示词中的 [n] 一致，供前端渲染来源卡片 */
    private static List<Map<String, Object>> sources(List<KnowledgeHit> hits) {
        List<Map<String, Object>> sources = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            KnowledgeHit hit = hits.get(i);
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("index", i + 1);
            source.put("docId", hit.docId());
            source.put("title", hit.title());
            source.put("sourceType", hit.sourceType());
            source.put("text", hit.text());
            sources.add(source);
        }
        return sources;
    }

    /** 编号知识块文本：作为当前轮的前置消息，不进会话日志 */
    private static String knowledgeText(List<KnowledgeHit> hits) {
        StringBuilder text = new StringBuilder("知识库内容：\n");
        if (hits.isEmpty()) {
            text.append("（无命中）\n");
        } else {
            for (int i = 0; i < hits.size(); i++) {
                KnowledgeHit hit = hits.get(i);
                text.append("[").append(i + 1).append("] 《").append(hit.title()).append("》\n")
                        .append(hit.text()).append("\n\n");
            }
        }
        return text.toString();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("问答结果序列化失败", e);
        }
    }
}