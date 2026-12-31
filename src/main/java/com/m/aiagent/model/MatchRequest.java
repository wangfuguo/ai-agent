package com.m.aiagent.model;

import jakarta.validation.constraints.NotNull;

/**
 * 运单比对请求：一条公司运单 + 一条客户运单。
 */
public record MatchRequest(
        @NotNull(message = "companyWaybill 不能为空") Waybill companyWaybill,
        @NotNull(message = "customerWaybill 不能为空") Waybill customerWaybill) {
}