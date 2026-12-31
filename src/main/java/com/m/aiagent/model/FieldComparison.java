package com.m.aiagent.model;

/**
 * 单个字段的比对明细。
 *
 * @param fieldName     字段名，如 consigneeAddress
 * @param companyValue  公司运单中的值
 * @param customerValue 客户运单中的值
 * @param verdict       比对结论
 * @param comment       说明，如语义归一化的依据或冲突原因
 */
public record FieldComparison(
        String fieldName,
        String companyValue,
        String customerValue,
        Verdict verdict,
        String comment) {

    public enum Verdict {
        /** 精确一致 */
        MATCH,
        /** 归一化/语义层面一致 */
        SEMANTIC_MATCH,
        /** 冲突 */
        CONFLICT,
        /** 一方缺失，无法比对 */
        MISSING
    }
}