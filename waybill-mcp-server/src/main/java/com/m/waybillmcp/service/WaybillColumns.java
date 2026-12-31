package com.m.waybillmcp.service;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * t_opr_waybill 字段白名单。敏感字段（收款人/开户行/银行卡号）完全排除，
 * 不出现在任何 SELECT 列表、schema 描述与查询结果中。
 */
public final class WaybillColumns {

    public static final String TABLE = "t_opr_waybill";

    /** 敏感字段黑名单：SQL 文本中出现即拒绝，结果集中按列名二次过滤 */
    public static final Set<String> SENSITIVE = Set.of("payee", "opening_bank", "due_bank_card_no");

    /** 可查询字段（60 列中排除 3 个敏感列），与线上表结构一致 */
    public static final List<String> QUERYABLE = List.of(
            "id", "code", "dispatch_code", "destination_org_code",
            "against_station_confirm_time", "departure_time", "actual_departure_time",
            "operation_departure_time", "arrival_time", "actual_arrival_time",
            "confirm_arrival_time", "operation_arrival_time", "next_station_arrival_time",
            "next_station_id", "sign_time", "sign_user", "receipt_codes",
            "weight", "volume", "number", "actual_time_consume_hour", "actual_time_consume_min",
            "on_time_flag", "over_time", "over_time_min", "fix_duty_flag",
            "receipt_status", "receipt_sign_user", "receipt_sign_time", "receipt_handover_flag",
            "receipt_attachment", "gps_status", "gps_sign_user", "gps_sign_time", "gps_handover_flag",
            "oil_card_status", "oil_card_sign_user", "oil_card_sign_time", "oil_card_handover_flag",
            "status", "driver_status", "invalid_reason", "departure_flag",
            "arrival_loading_place_time", "unload_confirm_time", "unload_confirm_url",
            "arrival_loading_place_url", "remark", "freeze_flag", "special_flag", "focus_on_flag",
            "delete_flag", "create_time", "create_user", "modify_time", "modify_user",
            "departure_number");

    public static final String SELECT_LIST = QUERYABLE.stream()
            .map(c -> "`" + c + "`")
            .collect(Collectors.joining(", "));

    private WaybillColumns() {
    }
}