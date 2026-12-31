package com.m.aiagent.service;

/**
 * 回单号识别失败（视觉模型调用异常、输出解析失败等）。
 */
public class ReceiptExtractException extends RuntimeException {

    public ReceiptExtractException(String message, Throwable cause) {
        super(message, cause);
    }
}