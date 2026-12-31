package com.m.waybillmcp.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 运单只读查询。所有查询强制 LIMIT 与超时（见 McpServerConfig 的 JdbcTemplate 定制），
 * 结果集统一做敏感列二次过滤与时间值字符串化。
 */
@Service
public class WaybillQueryService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;
    private final SqlGuard sqlGuard;

    public WaybillQueryService(JdbcTemplate jdbcTemplate,
                               NamedParameterJdbcTemplate namedJdbcTemplate,
                               SqlGuard sqlGuard) {
        this.jdbcTemplate = jdbcTemplate;
        this.namedJdbcTemplate = namedJdbcTemplate;
        this.sqlGuard = sqlGuard;
    }

    /** 按运单编号精确查单（唯一索引），未命中返回 null */
    public Map<String, Object> getByCode(String code) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + WaybillColumns.SELECT_LIST + " FROM " + WaybillColumns.TABLE + " WHERE code = ?",
                code);
        return rows.isEmpty() ? null : cleanRow(rows.get(0));
    }

    /** 白名单字段条件查询，按实际发车时间倒序，强制分页 */
    public List<Map<String, Object>> queryWaybills(Map<String, Object> args) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        appendEq(where, params, args, "dispatchCode", "dispatch_code");
        appendEq(where, params, args, "status", "status");
        appendEq(where, params, args, "driverStatus", "driver_status");
        appendEq(where, params, args, "destinationOrgCode", "destination_org_code");
        appendTime(where, params, args, "departureTimeFrom", "actual_departure_time", ">=");
        appendTime(where, params, args, "departureTimeTo", "actual_departure_time", "<=");
        appendTime(where, params, args, "signTimeFrom", "sign_time", ">=");
        appendTime(where, params, args, "signTimeTo", "sign_time", "<=");

        int limit = clamp(intArg(args, "limit", 20), 1, SqlGuard.MAX_LIMIT);
        int offset = Math.max(0, intArg(args, "offset", 0));
        params.addValue("limit", limit).addValue("offset", offset);

        String sql = "SELECT " + WaybillColumns.SELECT_LIST + " FROM " + WaybillColumns.TABLE + where
                + " ORDER BY actual_departure_time DESC LIMIT :limit OFFSET :offset";
        return cleanRows(namedJdbcTemplate.queryForList(sql, params));
    }

    /** 兜底只读 SQL：SqlGuard 校验改写后执行 */
    public List<Map<String, Object>> executeReadonlySql(String sql) {
        String safeSql = sqlGuard.sanitize(sql);
        return cleanRows(jdbcTemplate.queryForList(safeSql));
    }

    private void appendEq(StringBuilder where, MapSqlParameterSource params,
                          Map<String, Object> args, String argName, String column) {
        Object value = args.get(argName);
        if (value != null && !value.toString().isBlank()) {
            where.append(" AND `").append(column).append("` = :").append(argName);
            params.addValue(argName, value.toString());
        }
    }

    private void appendTime(StringBuilder where, MapSqlParameterSource params,
                            Map<String, Object> args, String argName, String column, String op) {
        Object value = args.get(argName);
        if (value != null && !value.toString().isBlank()) {
            where.append(" AND `").append(column).append("` ").append(op).append(" :").append(argName);
            params.addValue(argName, parseTime(value.toString()));
        }
    }

    /** 接受 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd（按当日 00:00:00） */
    private Timestamp parseTime(String text) {
        String trimmed = text.strip();
        try {
            if (trimmed.length() <= 10) {
                return Timestamp.valueOf(LocalDate.parse(trimmed).atStartOfDay());
            }
            return Timestamp.valueOf(LocalDateTime.parse(trimmed, DATE_TIME));
        } catch (Exception e) {
            throw new IllegalArgumentException("时间格式应为 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd：" + text);
        }
    }

    private int intArg(Map<String, Object> args, String name, int defaultValue) {
        Object value = args.get(name);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(value.toString().strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " 必须是整数：" + value);
        }
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private List<Map<String, Object>> cleanRows(List<Map<String, Object>> rows) {
        return rows.stream().map(this::cleanRow).toList();
    }

    /** 敏感列二次过滤（防 SELECT *）；时间值转字符串便于 LLM 阅读。
     * 注意 mysql-connector-j 9.x 的 DATETIME 返回 LocalDateTime，H2 返回 Timestamp，两者都要处理 */
    Map<String, Object> cleanRow(Map<String, Object> row) {
        Map<String, Object> cleaned = new LinkedHashMap<>();
        row.forEach((key, value) -> {
            if (WaybillColumns.SENSITIVE.contains(key.toLowerCase(Locale.ROOT))) {
                return;
            }
            if (value instanceof Timestamp ts) {
                cleaned.put(key, DATE_TIME.format(ts.toLocalDateTime()));
            } else if (value instanceof LocalDateTime ldt) {
                cleaned.put(key, DATE_TIME.format(ldt));
            } else if (value instanceof java.sql.Date || value instanceof java.sql.Time
                    || value instanceof LocalDate || value instanceof LocalTime) {
                cleaned.put(key, value.toString());
            } else {
                cleaned.put(key, value);
            }
        });
        return cleaned;
    }
}