package com.m.aiagent.controller;

import com.m.aiagent.model.ReceiptExtractResult;
import com.m.aiagent.model.ReceiptVerifyResult;
import com.m.aiagent.service.ReceiptExtractService;
import com.m.aiagent.service.ReceiptSampleStore;
import com.m.aiagent.service.ReceiptVerifyService;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

@RestController
@RequestMapping("/api/receipt")
public class ReceiptController {

    private final ReceiptSampleStore sampleStore;
    private final ReceiptVerifyService verifyService;
    private final ReceiptExtractService extractService;

    public ReceiptController(ReceiptSampleStore sampleStore, ReceiptVerifyService verifyService,
                             ReceiptExtractService extractService) {
        this.sampleStore = sampleStore;
        this.verifyService = verifyService;
        this.extractService = extractService;
    }

    /** 上传某客户的回单样例图片（每客户最多 3 张） */
    @PostMapping("/samples/{customerId}")
    public Map<String, Object> uploadSample(@PathVariable String customerId,
                                            @RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("上传文件为空");
        }
        int count = sampleStore.addSample(customerId, file.getOriginalFilename(), readBytes(file));
        return Map.of("customerId", customerId, "sampleCount", count);
    }

    /** 列出已有样例的客户及样例数 */
    @GetMapping("/samples")
    public Map<String, Integer> listSamples() {
        return sampleStore.listCustomers();
    }

    /** 核验：判断上传的图片是否为指定客户的回单 */
    @PostMapping("/verify")
    public ReceiptVerifyResult verify(@RequestParam("customerId") String customerId,
                                      @RequestParam("image") MultipartFile image) {
        if (image.isEmpty()) {
            throw new IllegalArgumentException("待核验图片为空");
        }
        return verifyService.verify(customerId, image.getOriginalFilename(), readBytes(image));
    }

    /** 流式核验：SSE 推送 delta/result/error 事件 */
    @PostMapping(value = "/verify/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> verifyStream(@RequestParam("customerId") String customerId,
                                                      @RequestParam("image") MultipartFile image) {
        if (image.isEmpty()) {
            throw new IllegalArgumentException("待核验图片为空");
        }
        return verifyService.verifyStream(customerId, image.getOriginalFilename(), readBytes(image));
    }

    /** 识别：提取图片中的回单号与关键字段 */
    @PostMapping("/extract")
    public ReceiptExtractResult extract(@RequestParam("customerId") String customerId,
                                        @RequestParam("image") MultipartFile image) {
        if (image.isEmpty()) {
            throw new IllegalArgumentException("待识别图片为空");
        }
        return extractService.extract(customerId, image.getOriginalFilename(), readBytes(image));
    }

    /** 流式识别：SSE 推送 delta/result/error 事件 */
    @PostMapping(value = "/extract/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> extractStream(@RequestParam("customerId") String customerId,
                                                       @RequestParam("image") MultipartFile image) {
        if (image.isEmpty()) {
            throw new IllegalArgumentException("待识别图片为空");
        }
        return extractService.extractStream(customerId, image.getOriginalFilename(), readBytes(image));
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败: " + file.getOriginalFilename(), e);
        }
    }
}