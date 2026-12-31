package com.m.aiagent.service;

/** 知识编译（Wiki 编译 Agent）失败，统一映射为 502 */
public class WikiCompileException extends RuntimeException {

    public WikiCompileException(String message, Throwable cause) {
        super(message, cause);
    }
}