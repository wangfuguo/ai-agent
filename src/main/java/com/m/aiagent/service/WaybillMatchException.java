package com.m.aiagent.service;

/**
 * 运单比对失败（模型调用异常、输出解析失败等）。
 */
public class WaybillMatchException extends RuntimeException {

    public WaybillMatchException(String message, Throwable cause) {
        super(message, cause);
    }
}