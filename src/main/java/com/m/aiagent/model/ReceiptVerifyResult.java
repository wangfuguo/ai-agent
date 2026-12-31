package com.m.aiagent.model;

import java.util.List;

/**
 * 回单核验结果（由视觉模型结构化输出直接映射）。
 *
 * @param customerReceipt 待核验图片是否为该客户的回单
 * @param confidence      置信度，0~1
 * @param reason          中文判定理由
 * @param matchedFeatures 命中的具体特征，如"抬头一致""表格结构一致"，判否时可为空列表
 */
public record ReceiptVerifyResult(
        boolean customerReceipt,
        double confidence,
        String reason,
        List<String> matchedFeatures) {
}