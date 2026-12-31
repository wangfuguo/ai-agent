package com.m.aiagent.model;

import java.util.List;

/**
 * 运单比对结果（由 LLM 结构化输出直接映射）。
 *
 * @param sameWaybill      是否判定为同一运单
 * @param confidence       置信度，0~1
 * @param reason           中文判定理由，说明关键一致点与冲突点
 * @param fieldComparisons 逐字段比对明细
 */
public record MatchResult(
        boolean sameWaybill,
        double confidence,
        String reason,
        List<FieldComparison> fieldComparisons) {
}