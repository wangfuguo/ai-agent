package com.m.aiagent.model;

/**
 * 运单信息。公司运单与客户运单共用此结构，字段允许缺失（null）。
 *
 * @param waybillNo        运单号（双方编号体系可能不同，仅作参考）
 * @param shipperName      发货人/发货公司名称
 * @param shipperPhone     发货人电话
 * @param shipperAddress   发货地址
 * @param consigneeName    收货人/收货公司名称
 * @param consigneePhone   收货人电话
 * @param consigneeAddress 收货地址
 * @param cargoName        货物名称
 * @param weightKg         货物重量（千克）
 * @param quantity         件数
 * @param shipDate         发货日期，格式 yyyy-MM-dd
 */
public record Waybill(
        String waybillNo,
        String shipperName,
        String shipperPhone,
        String shipperAddress,
        String consigneeName,
        String consigneePhone,
        String consigneeAddress,
        String cargoName,
        Double weightKg,
        Integer quantity,
        String shipDate) {
}