package com.m.waybillmcp.service;

import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 只读 SQL 安全防护：
 * 1. 仅允许单条 PlainSelect（拒绝注释、多语句、UNION 等集合操作、INTO、FOR UPDATE）
 * 2. 表名仅限 t_opr_waybill（可带 tms. 前缀）
 * 3. 敏感字段名出现在 SQL 任何位置即拒绝
 * 4. 强制 LIMIT ≤ 200，缺省补 200
 */
@Component
public class SqlGuard {

    public static final int MAX_LIMIT = 200;

    private static final Pattern SENSITIVE_PATTERN = Pattern.compile(
            "(?i)\\b(payee|opening_bank|due_bank_card_no)\\b");

    private static final Pattern FORBIDDEN_CLAUSE = Pattern.compile(
            "(?i)\\b(for\\s+update|lock\\s+in\\s+share\\s+mode|into\\s+outfile|into\\s+dumpfile)\\b");

    /** 校验并改写 SQL，返回可安全执行的语句；不合法时抛 IllegalArgumentException */
    public String sanitize(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        String trimmed = sql.strip();
        if (trimmed.contains("--") || trimmed.contains("/*") || trimmed.contains("#")) {
            throw new IllegalArgumentException("不允许 SQL 注释");
        }
        String body = trimmed.endsWith(";") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        if (body.contains(";")) {
            throw new IllegalArgumentException("只允许单条语句");
        }
        if (SENSITIVE_PATTERN.matcher(body).find()) {
            throw new IllegalArgumentException("SQL 涉及敏感字段（payee/opening_bank/due_bank_card_no），已拒绝");
        }
        if (FORBIDDEN_CLAUSE.matcher(body).find()) {
            throw new IllegalArgumentException("不允许加锁或导出文件子句");
        }

        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(body);
        } catch (Exception e) {
            throw new IllegalArgumentException("SQL 解析失败：" + e.getMessage());
        }
        if (!(statement instanceof PlainSelect select)) {
            throw new IllegalArgumentException("只允许单条 SELECT 查询（不支持 UNION/子查询写操作等复杂形式）");
        }
        if (select.getIntoTables() != null && !select.getIntoTables().isEmpty()) {
            throw new IllegalArgumentException("不允许 SELECT INTO");
        }
        if (select.getForUpdateTable() != null) {
            throw new IllegalArgumentException("不允许 FOR UPDATE");
        }

        List<String> tables = new TablesNamesFinder().getTableList((Statement) select);
        if (tables.isEmpty()) {
            throw new IllegalArgumentException("查询必须访问 " + WaybillColumns.TABLE + " 表");
        }
        for (String table : tables) {
            String normalized = table.replace("`", "").toLowerCase(Locale.ROOT);
            if (!normalized.equals(WaybillColumns.TABLE) && !normalized.equals("tms." + WaybillColumns.TABLE)) {
                throw new IllegalArgumentException("只允许查询 " + WaybillColumns.TABLE + " 表，出现：" + table);
            }
        }

        Limit limit = select.getLimit();
        if (limit == null) {
            limit = new Limit();
            select.setLimit(limit);
        }
        if (!(limit.getRowCount() instanceof LongValue rowCount) || rowCount.getValue() > MAX_LIMIT) {
            limit.setRowCount(new LongValue(MAX_LIMIT));
        }
        return select.toString();
    }
}