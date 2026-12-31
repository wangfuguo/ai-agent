package com.m.aiagent.model;

/**
 * Wiki 规则草稿：观察记录经编译 Agent 提炼出的规则提案，须人工审核后才合入正式规则页。
 *
 * @param draftId      草稿编号（D001 起，页内递增）
 * @param targetRuleId 拟更新的现有规则 ruleId；null 表示新增规则提案
 * @param title        规则标题
 * @param content      规则内容（含冲突说明，供审核人仲裁）
 * @param source       来源（如 observations）
 * @param createdAt    创建时间
 */
public record WikiDraft(
        String draftId,
        String targetRuleId,
        String title,
        String content,
        String source,
        String createdAt) {
}