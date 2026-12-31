package com.m.aiagent.controller;

import com.m.aiagent.service.ChatImageStore;
import com.m.aiagent.service.RouterService;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.UncheckedIOException;

@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final RouterService routerService;
    private final ChatImageStore imageStore;

    public AgentController(RouterService routerService, ChatImageStore imageStore) {
        this.routerService = routerService;
        this.imageStore = imageStore;
    }

    /** 路由 Agent 对话：SSE 推送 delta/tool/result/error；图片随消息上传，以引用交给工具 */
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestParam("message") String message,
                                              @RequestParam(value = "customerId", required = false) String customerId,
                                              @RequestParam(value = "image", required = false) MultipartFile image) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message 不能为空");
        }
        String ref = null;
        String fileName = null;
        if (image != null && !image.isEmpty()) {
            fileName = image.getOriginalFilename();
            ref = imageStore.put(fileName, readBytes(image));
        }
        return routerService.chat(message, customerId, ref, fileName);
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败: " + file.getOriginalFilename(), e);
        }
    }
}