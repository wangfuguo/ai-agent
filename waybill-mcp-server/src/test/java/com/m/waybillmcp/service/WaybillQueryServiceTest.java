package com.m.waybillmcp.service;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** H2（MySQL 模式）同构表验证查询逻辑与敏感列过滤 */
class WaybillQueryServiceTest {

    private static final String DDL = """
            CREATE TABLE t_opr_waybill (
              id varchar(36) NOT NULL,
              code varchar(50) NOT NULL,
              dispatch_code varchar(50) NOT NULL,
              destination_org_code varchar(50),
              against_station_confirm_time timestamp,
              departure_time timestamp,
              actual_departure_time timestamp,
              operation_departure_time timestamp,
              arrival_time timestamp,
              actual_arrival_time timestamp,
              confirm_arrival_time timestamp,
              operation_arrival_time timestamp,
              next_station_arrival_time timestamp,
              next_station_id varchar(36),
              sign_time timestamp,
              sign_user varchar(255),
              receipt_codes varchar(1000),
              weight decimal(11,4),
              volume decimal(11,4),
              `number` decimal(11,4),
              actual_time_consume_hour int,
              actual_time_consume_min int,
              on_time_flag tinyint,
              over_time varchar(255),
              over_time_min bigint,
              fix_duty_flag tinyint,
              receipt_status varchar(255),
              receipt_sign_user varchar(255),
              receipt_sign_time timestamp,
              receipt_handover_flag tinyint,
              receipt_attachment varchar(4000),
              gps_status varchar(255),
              gps_sign_user varchar(255),
              gps_sign_time timestamp,
              gps_handover_flag tinyint,
              oil_card_status varchar(255),
              oil_card_sign_user varchar(255),
              oil_card_sign_time timestamp,
              oil_card_handover_flag tinyint,
              payee varchar(255),
              opening_bank varchar(255),
              due_bank_card_no varchar(255),
              status varchar(50),
              driver_status varchar(50),
              invalid_reason varchar(4000),
              departure_flag tinyint,
              arrival_loading_place_time timestamp,
              unload_confirm_time timestamp,
              unload_confirm_url varchar(4000),
              arrival_loading_place_url varchar(4000),
              remark varchar(4000),
              freeze_flag tinyint,
              special_flag tinyint,
              focus_on_flag tinyint,
              delete_flag tinyint,
              create_time timestamp,
              create_user varchar(255),
              modify_time timestamp,
              modify_user varchar(255),
              departure_number varchar(50),
              PRIMARY KEY (id),
              UNIQUE (code)
            )
            """;

    private WaybillQueryService service;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:waybill_" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.setQueryTimeout(10);
        jdbcTemplate.setMaxRows(SqlGuard.MAX_LIMIT);
        jdbcTemplate.execute(DDL);
        jdbcTemplate.update("""
                INSERT INTO t_opr_waybill
                (id, code, dispatch_code, status, driver_status, actual_departure_time, sign_time,
                 weight, payee, opening_bank, due_bank_card_no)
                VALUES ('id-1', 'W001', 'D001', 'SIGNED', 'SIGNED', '2026-12-20 08:00:00', '2026-12-22 10:00:00',
                        12.5, '张三', '某银行', '6222000000000000'),
                       ('id-2', 'W002', 'D002', 'IN_TRANSIT', 'STARTED', '2026-12-25 09:30:00', NULL,
                        8.0, '李四', '某银行', '6222000000000001'),
                       ('id-3', 'W003', 'D003', 'SIGNED', 'SIGNED', '2026-12-28 14:00:00', '2026-12-30 16:00:00',
                        3.2, '王五', '某银行', '6222000000000002')
                """);
        service = new WaybillQueryService(jdbcTemplate, new NamedParameterJdbcTemplate(jdbcTemplate), new SqlGuard());
    }

    @Test
    void getByCodeReturnsRowWithoutSensitiveFields() {
        Map<String, Object> row = service.getByCode("W001");
        assertThat(row).isNotNull();
        assertThat(row.get("code")).isEqualTo("W001");
        assertThat(row.get("status")).isEqualTo("SIGNED");
        assertThat(row.get("actual_departure_time")).isEqualTo("2026-12-20 08:00:00");
        assertThat(row.keySet()).doesNotContainAnyElementsOf(WaybillColumns.SENSITIVE);
    }

    @Test
    void getByCodeReturnsNullWhenNotFound() {
        assertThat(service.getByCode("NOPE")).isNull();
    }

    @Test
    void queryWaybillsFiltersByStatusOrderedByDepartureDesc() {
        List<Map<String, Object>> rows = service.queryWaybills(Map.of("status", "SIGNED"));
        assertThat(rows).extracting(r -> r.get("code")).containsExactly("W003", "W001");
        assertThat(rows.get(0).keySet()).doesNotContainAnyElementsOf(WaybillColumns.SENSITIVE);
    }

    @Test
    void queryWaybillsFiltersByTimeRange() {
        List<Map<String, Object>> rows = service.queryWaybills(Map.of(
                "departureTimeFrom", "2026-12-25", "departureTimeTo", "2026-12-31 23:59:59"));
        assertThat(rows).extracting(r -> r.get("code")).containsExactly("W003", "W002");
    }

    @Test
    void queryWaybillsClampsLimitAndOffset() {
        assertThat(service.queryWaybills(Map.of("limit", 1))).hasSize(1);
        assertThat(service.queryWaybills(Map.of("limit", 0))).hasSize(1);
        assertThat(service.queryWaybills(Map.of("limit", 1000, "offset", 2))).hasSize(1);
    }

    @Test
    void queryWaybillsRejectsBadTimeFormat() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                service.queryWaybills(Map.of("departureTimeFrom", "2026/12/25")));
    }

    @Test
    void executeReadonlySqlFiltersSensitiveColumnsFromSelectStar() {
        List<Map<String, Object>> rows = service.executeReadonlySql("SELECT * FROM t_opr_waybill");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).keySet()).doesNotContainAnyElementsOf(WaybillColumns.SENSITIVE);
    }

    @Test
    void executeReadonlySqlSupportsAggregation() {
        List<Map<String, Object>> rows = service.executeReadonlySql(
                "SELECT status, COUNT(*) AS cnt FROM t_opr_waybill GROUP BY status ORDER BY cnt DESC");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("status")).isEqualTo("SIGNED");
        assertThat(((Number) rows.get(0).get("cnt")).intValue()).isEqualTo(2);
    }

    @Test
    void executeReadonlySqlRejectsWriteStatement() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                service.executeReadonlySql("UPDATE t_opr_waybill SET status = 'DELETE'"));
    }

    @Test
    void cleanRowHandlesMysqlDriverJavaTimeTypes() {
        // mysql-connector-j 9.x 的 DATETIME 返回 LocalDateTime（而非 Timestamp）
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("actual_departure_time", LocalDateTime.of(2026, 12, 31, 8, 30, 0));
        row.put("sign_time", Timestamp.valueOf("2026-12-31 10:00:00"));
        row.put("payee", "敏感值");
        Map<String, Object> cleaned = service.cleanRow(row);
        assertThat(cleaned.get("actual_departure_time")).isEqualTo("2026-12-31 08:30:00");
        assertThat(cleaned.get("sign_time")).isEqualTo("2026-12-31 10:00:00");
        assertThat(cleaned).doesNotContainKey("payee");
    }
}