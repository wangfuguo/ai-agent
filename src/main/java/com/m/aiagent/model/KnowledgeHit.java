package com.m.aiagent.model;

/** 企业知识库检索命中块：供问答来源引用与调试检索接口返回 */
public record KnowledgeHit(String docId, String title, String sourceType, String text) {
}