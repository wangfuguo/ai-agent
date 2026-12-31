package com.m.aiagent.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话图片暂存：聊天上传的图片以 ref 引用交给工具取用，避免 base64 穿过模型上下文。
 * 请求结束（SSE doFinally）即清理，不做持久化。
 */
@Component
public class ChatImageStore {

    public record Image(String fileName, byte[] data) {
    }

    private final Map<String, Image> images = new ConcurrentHashMap<>();

    public String put(String fileName, byte[] data) {
        String ref = UUID.randomUUID().toString();
        images.put(ref, new Image(fileName, data));
        return ref;
    }

    public Image get(String ref) {
        return ref == null ? null : images.get(ref);
    }

    public void remove(String ref) {
        if (ref != null) {
            images.remove(ref);
        }
    }
}