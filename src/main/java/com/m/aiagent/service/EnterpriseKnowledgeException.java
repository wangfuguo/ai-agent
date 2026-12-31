package com.m.aiagent.service;

/** 企业知识库上游失败：URL 抓取失败、Tika 文档解析异常等，映射为 502 */
public class EnterpriseKnowledgeException extends RuntimeException {

    public EnterpriseKnowledgeException(String message) {
        super(message);
    }

    public EnterpriseKnowledgeException(String message, Throwable cause) {
        super(message, cause);
    }
}