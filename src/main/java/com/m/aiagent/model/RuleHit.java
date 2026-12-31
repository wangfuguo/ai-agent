package com.m.aiagent.model;

/**
 * 带来源引用的规则召回结果。
 *
 * @param ruleId 命中的 Wiki 规则编号，遗留未编译块为空串
 * @param page   来源 Wiki 页主题，遗留未编译块为空串
 * @param text   规则文本（含 [ruleId] 标题前缀）
 */
public record RuleHit(
        String ruleId,
        String page,
        String text) {
}