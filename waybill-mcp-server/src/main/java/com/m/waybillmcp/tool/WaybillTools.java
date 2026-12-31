package com.m.waybillmcp.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.waybillmcp.service.WaybillQueryService;
import com.m.waybillmcp.service.WaybillSchemaService;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 4 个 MCP 工具：get_waybill / query_waybills / describe_waybill_schema / execute_readonly_sql。
 * 业务异常以 isError=true 的文本返回，让 LLM 能看到原因并自行修正。
 */
@Component
public class WaybillTools {

    private final WaybillQueryService queryService;
    private final WaybillSchemaService schemaService;
    private final ObjectMapper objectMapper;
    private final List<SyncToolSpecification> specifications;

    public WaybillTools(WaybillQueryService queryService,
                        WaybillSchemaService schemaService,
                        ObjectMapper mcpObjectMapper) {
        this.queryService = queryService;
        this.schemaService = schemaService;
        this.objectMapper = mcpObjectMapper;
        this.specifications = List.of(
                tool("get_waybill",
                        "按运单编号精确查询一条运单的全部非敏感字段（走唯一索引，最快）。",
                        """
                        {"type":"object","properties":{
                          "code":{"type":"string","description":"运单编号，如 Y261230000297"}
                        },"required":["code"]}
                        """,
                        args -> {
                            String code = requireString(args, "code");
                            Map<String, Object> waybill = queryService.getByCode(code);
                            return waybill == null
                                    ? Map.of("found", false, "code", code)
                                    : Map.of("found", true, "waybill", waybill);
                        }),
                tool("query_waybills",
                        "按条件分页查询运单列表，按实际发车时间倒序。所有过滤字段均可选，"
                                + "建议至少带一个索引条件（status/driverStatus/时间范围等）。"
                                + "时间格式 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd。",
                        """
                        {"type":"object","properties":{
                          "dispatchCode":{"type":"string","description":"派车单编号（唯一索引）"},
                          "status":{"type":"string","description":"运单状态：WAIT_DEPART/IN_TRANSIT/IN/SIGNED/BEEN_ABANDONED/DELETE"},
                          "driverStatus":{"type":"string","description":"司机状态：ASSIGNED/STARTED/BY_STATION/UNLOAD/RECEIVED/SIGNED/IN/BEEN_ABANDONED"},
                          "destinationOrgCode":{"type":"string","description":"目的分区编号"},
                          "departureTimeFrom":{"type":"string","description":"实际发车时间下界"},
                          "departureTimeTo":{"type":"string","description":"实际发车时间上界"},
                          "signTimeFrom":{"type":"string","description":"签收时间下界"},
                          "signTimeTo":{"type":"string","description":"签收时间上界"},
                          "limit":{"type":"integer","description":"返回条数，默认 20，上限 200"},
                          "offset":{"type":"integer","description":"偏移量，默认 0"}
                        }}
                        """,
                        args -> {
                            List<Map<String, Object>> rows = queryService.queryWaybills(args);
                            return Map.of("count", rows.size(), "rows", rows);
                        }),
                tool("describe_waybill_schema",
                        "返回运单表的字段名/类型/中文含义与状态枚举值。写 SQL 前先调用本工具了解表结构。",
                        """
                        {"type":"object","properties":{}}
                        """,
                        args -> schemaService.describe()),
                tool("execute_readonly_sql",
                        "对运单表执行只读 SELECT（兜底灵活查询，适合统计聚合）。限制：单条 SELECT、"
                                + "仅限 t_opr_waybill 表、强制 LIMIT ≤ 200、查询超时 10 秒、"
                                + "禁止注释与敏感字段（payee/opening_bank/due_bank_card_no）。"
                                + "748 万行大表：务必带索引条件，避免全表扫描。",
                        """
                        {"type":"object","properties":{
                          "sql":{"type":"string","description":"单条 SELECT 语句，如 SELECT status, COUNT(*) AS cnt FROM t_opr_waybill GROUP BY status"}
                        },"required":["sql"]}
                        """,
                        args -> {
                            String sql = requireString(args, "sql");
                            List<Map<String, Object>> rows = queryService.executeReadonlySql(sql);
                            return Map.of("count", rows.size(), "rows", rows);
                        }));
    }

    public List<SyncToolSpecification> specifications() {
        return specifications;
    }

    private SyncToolSpecification tool(String name, String description, String inputSchema,
                                       Function<Map<String, Object>, Object> handler) {
        return new SyncToolSpecification(new Tool(name, description, inputSchema), (exchange, args) -> {
            try {
                return new CallToolResult(objectMapper.writeValueAsString(handler.apply(args)), false);
            } catch (Exception e) {
                return new CallToolResult("查询失败：" + e.getMessage(), true);
            }
        });
    }

    private String requireString(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("缺少必填参数 " + name);
        }
        return value.toString().strip();
    }
}