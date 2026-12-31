package com.m.aiagent.service;

/**
 * 回单核验失败（视觉模型调用异常、输出解析失败等）。
 */
public class ReceiptVerifyException extends RuntimeException {

    public ReceiptVerifyException(String message, Throwable cause) {
        super(message, cause);
    }
}