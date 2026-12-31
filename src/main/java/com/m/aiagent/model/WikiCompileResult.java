package com.m.aiagent.model;

import java.util.List;

/**
 * 编译 Agent 的结构化输出：合并后的完整规则集 + 硬冲突描述。
 * ruleId 为 null 表示新规则，由代码分配页内编号；非 null 表示更新现有规则。
 */
public record WikiCompileResult(
        List<CompiledRule> rules,
        List<String> conflicts) {

    public record CompiledRule(
            String ruleId,
            String title,
            String content) {
    }
}