package com.m.waybillmcp.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class SqlGuardTest {

    private final SqlGuard guard = new SqlGuard();

    @Test
    void addsDefaultLimitWhenMissing() {
        String safe = guard.sanitize("SELECT code FROM t_opr_waybill WHERE status = 'SIGNED'");
        assertThat(safe).containsIgnoringCase("LIMIT 200");
    }

    @Test
    void clampsOversizedLimit() {
        String safe = guard.sanitize("SELECT code FROM t_opr_waybill LIMIT 500");
        assertThat(safe).containsIgnoringCase("LIMIT 200").doesNotContain("500");
    }

    @Test
    void keepsSmallLimit() {
        String safe = guard.sanitize("SELECT code FROM t_opr_waybill LIMIT 10");
        assertThat(safe).containsIgnoringCase("LIMIT 10");
    }

    @Test
    void keepsOffsetAndClampsRowCount() {
        String safe = guard.sanitize("SELECT code FROM t_opr_waybill LIMIT 50, 999");
        assertThat(safe).contains("50").containsIgnoringCase("LIMIT");
        assertThat(safe).doesNotContain("999");
    }

    @Test
    void allowsSchemaPrefixAndBackticks() {
        assertThat(guard.sanitize("SELECT code FROM tms.t_opr_waybill LIMIT 1")).contains("tms.t_opr_waybill");
        assertThat(guard.sanitize("SELECT code FROM `t_opr_waybill` LIMIT 1")).contains("t_opr_waybill");
    }

    @Test
    void allowsAggregation() {
        String safe = guard.sanitize("SELECT status, COUNT(*) AS cnt FROM t_opr_waybill GROUP BY status");
        assertThat(safe).containsIgnoringCase("GROUP BY").containsIgnoringCase("LIMIT 200");
    }

    @Test
    void allowsSubqueryOnSameTable() {
        String safe = guard.sanitize(
                "SELECT code FROM t_opr_waybill WHERE dispatch_code IN "
                        + "(SELECT dispatch_code FROM t_opr_waybill WHERE status = 'SIGNED')");
        assertThat(safe).containsIgnoringCase("LIMIT 200");
    }

    @Test
    void rejectsWriteStatements() {
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("UPDATE t_opr_waybill SET status = 'DELETE'"));
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("DELETE FROM t_opr_waybill"));
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("INSERT INTO t_opr_waybill (id) VALUES ('x')"));
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("DROP TABLE t_opr_waybill"));
    }

    @Test
    void rejectsMultipleStatements() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill; DELETE FROM t_opr_waybill"));
    }

    @Test
    void rejectsComments() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill -- x"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT /*+ MAX_EXECUTION_TIME(1) */ code FROM t_opr_waybill"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill # x"));
    }

    @Test
    void rejectsOtherTables() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT * FROM t_opr_user"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT a.code FROM t_opr_waybill a JOIN t_opr_user b ON a.id = b.id"));
    }

    @Test
    void rejectsTablelessSelect() {
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("SELECT 1"));
    }

    @Test
    void rejectsSensitiveColumns() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT payee FROM t_opr_waybill"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill WHERE due_bank_card_no = '6222'"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT OPENING_BANK FROM t_opr_waybill"));
    }

    @Test
    void rejectsLockingAndOutfile() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill FOR UPDATE"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill INTO OUTFILE '/tmp/x'"));
    }

    @Test
    void rejectsUnion() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                guard.sanitize("SELECT code FROM t_opr_waybill UNION SELECT code FROM t_opr_waybill"));
    }

    @Test
    void rejectsBlankSql() {
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize("  "));
        assertThatIllegalArgumentException().isThrownBy(() -> guard.sanitize(null));
    }

    @Test
    void whitelistHas57ColumnsWithoutSensitiveOnes() {
        assertThat(WaybillColumns.QUERYABLE).hasSize(57);
        assertThat(WaybillColumns.QUERYABLE).doesNotContainAnyElementsOf(WaybillColumns.SENSITIVE);
    }
}