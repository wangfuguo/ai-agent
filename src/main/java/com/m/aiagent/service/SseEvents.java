package com.m.aiagent.service;

import org.springframework.http.codec.ServerSentEvent;

/**
 * SSE 事件构造工具：delta（文本片段）/ result（结构化结果 JSON）/ error（错误信息）。
 */
final class SseEvents {

    private SseEvents() {
    }

    static ServerSentEvent<String> of(String event, String data) {
        return ServerSentEvent.<String>builder().event(event).data(data).build();
    }
}