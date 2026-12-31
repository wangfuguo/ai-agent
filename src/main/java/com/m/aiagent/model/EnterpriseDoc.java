package com.m.aiagent.model;

/**
 * 企业知识库文档元信息：docId 为入库时生成的 UUID，
 * sourceType 取值 file/url/entry，origin 为文件名/URL/固定描述，chunks 为向量块数。
 */
public record EnterpriseDoc(String docId, String title, String sourceType,
                            String origin, int chunks, String createdAt) {
}