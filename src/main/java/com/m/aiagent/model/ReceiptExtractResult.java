package com.m.aiagent.model;

/**
 * 回单号识别结果（由视觉模型结构化输出直接映射）。
 * 读不清的字段为 null，不做猜测。
 *
 * @param receiptNo    回单号（回单自身的编号，区别于运单号）
 * @param waybillNo    运单号
 * @param customerName 回单上印刷的客户公司名称
 * @param shipDate     日期，归一化为 yyyy-MM-dd
 * @param confidence   回单号识别可信度，0~1；receiptNo 为 null 时低于 0.5
 * @param reason       中文说明：号码位置、印刷/手写、识别依据
 */
public record ReceiptExtractResult(
        String receiptNo,
        String waybillNo,
        String customerName,
        String shipDate,
        double confidence,
        String reason) {
}