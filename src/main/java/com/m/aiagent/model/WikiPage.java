package com.m.aiagent.model;

import java.util.List;

/**
 * Wiki 规则页（编译产物）：向量库只索引本页的规则条目，不索引原始碎片。
 *
 * @param customerId 客户ID
 * @param topic      页主题，默认 rules
 * @param version    编译版本号，每次合并递增；0 表示页不存在
 * @param status     页状态，verified / draft
 * @param updatedAt  最近编译时间（ISO LocalDateTime）
 * @param sources    历次编译来源文件名
 * @param rules      合并后的完整规则集
 * @param conflicts  编译发现的硬冲突描述，待人工审核
 */
public record WikiPage(
        String customerId,
        String topic,
        int version,
        String status,
        String updatedAt,
        List<String> sources,
        List<WikiRule> rules,
        List<String> conflicts) {

    public static WikiPage empty(String customerId, String topic) {
        return new WikiPage(customerId, topic, 0, "verified", "", List.of(), List.of(), List.of());
    }
}