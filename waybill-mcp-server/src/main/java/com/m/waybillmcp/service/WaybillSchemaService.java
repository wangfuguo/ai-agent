package com.m.waybillmcp.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 表结构描述：实时读 information_schema 的列名/类型/中文注释（排除敏感列），
 * 并附带状态字段的 DISTINCT 枚举值（status/driver_status 均有索引，实测 <40ms）。
 */
@Service
public class WaybillSchemaService {

    private final JdbcTemplate jdbcTemplate;

    public WaybillSchemaService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Map<String, Object> describe() {
        List<Map<String, Object>> columns = jdbcTemplate.queryForList(
                "SELECT column_name AS name, column_type AS type, column_comment AS comment "
                        + "FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = '" + WaybillColumns.TABLE + "' "
                        + "ORDER BY ordinal_position").stream()
                .filter(col -> !WaybillColumns.SENSITIVE.contains(
                        String.valueOf(col.get("name")).toLowerCase(Locale.ROOT)))
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("table", WaybillColumns.TABLE);
        result.put("description", "运单表（约 748 万行）。code/dispatch_code 唯一索引；"
                + "status/driver_status/actual_departure_time/sign_time 等有普通索引。"
                + "敏感字段已永久排除。查询务必带索引条件与 LIMIT。");
        result.put("columns", columns);
        result.put("enums", Map.of(
                "status", distinctValues("status"),
                "driver_status", distinctValues("driver_status")));
        return result;
    }

    private List<Object> distinctValues(String column) {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT `" + column + "` FROM " + WaybillColumns.TABLE, Object.class);
    }
}