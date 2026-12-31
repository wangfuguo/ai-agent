package com.m.aiagent.model;

/**
 * Wiki 规则页中的单条编译产物。
 *
 * @param ruleId  页内稳定编号，如 R001，更新时保留
 * @param title   简短主题词
 * @param content 完整可执行的判定语句
 * @param status  verified（人工上传编译）/ draft（回写草稿，待审核）
 * @param source  最近一次编译来源文件名
 */
public record WikiRule(
        String ruleId,
        String title,
        String content,
        String status,
        String source) {
}