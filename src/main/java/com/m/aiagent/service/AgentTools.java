package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.Waybill;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 路由 Agent 的工具集（每请求新建实例，携带该请求的图片引用上下文与工具事件回调）。
 * 工具统一返回 JSON 字符串；业务异常包装为 {"error": ...} 交还模型自行解释，不中断对话流。
 */
public class AgentTools {

    private final ReceiptVerifyService verifyService;
    private final ReceiptExtractService extractService;
    private final WaybillMatchService matchService;
    private final KnowledgeService knowledgeService;
    private final WikiService wikiService;
    private final ChatImageStore imageStore;
    private final ObjectMapper objectMapper;
    private final Consumer<String> toolEvents;

    public AgentTools(ReceiptVerifyService verifyService, ReceiptExtractService extractService,
                      WaybillMatchService matchService, KnowledgeService knowledgeService,
                      WikiService wikiService, ChatImageStore imageStore, ObjectMapper objectMapper,
                      Consumer<String> toolEvents) {
        this.verifyService = verifyService;
        this.extractService = extractService;
        this.matchService = matchService;
        this.knowledgeService = knowledgeService;
        this.wikiService = wikiService;
        this.imageStore = imageStore;
        this.objectMapper = objectMapper;
        this.toolEvents = toolEvents;
    }

    @Tool(description = "核验图片是否为指定客户的回单。返回 JSON：customerReceipt/confidence/reason/matchedFeatures")
    public String verifyReceipt(@ToolParam(description = "客户ID") String customerId,
                                @ToolParam(description = "会话图片引用 ref") String imageRef) {
        toolEvents.accept("verifyReceipt(" + customerId + ")");
        ChatImageStore.Image image = imageStore.get(imageRef);
        if (image == null) {
            return error("图片引用不存在: " + imageRef + "，请确认会话已上传图片");
        }
        try {
            return objectMapper.writeValueAsString(
                    verifyService.verify(customerId, image.fileName(), image.data()));
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    @Tool(description = "提取图片中的回单号与关键字段。返回 JSON：receiptNo/waybillNo/customerName/shipDate/confidence/reason")
    public String extractReceipt(@ToolParam(description = "客户ID") String customerId,
                                 @ToolParam(description = "会话图片引用 ref") String imageRef) {
        toolEvents.accept("extractReceipt(" + customerId + ")");
        ChatImageStore.Image image = imageStore.get(imageRef);
        if (image == null) {
            return error("图片引用不存在: " + imageRef + "，请确认会话已上传图片");
        }
        try {
            return objectMapper.writeValueAsString(
                    extractService.extract(customerId, image.fileName(), image.data()));
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    @Tool(description = "比对两条运单是否为同一笔运输业务。入参为两条运单的 JSON 字符串，字段见 Waybill 结构；返回 JSON：sameWaybill/confidence/reason/fieldComparisons")
    public String matchWaybill(@ToolParam(description = "公司运单 JSON") String companyWaybillJson,
                               @ToolParam(description = "客户运单 JSON") String customerWaybillJson) {
        toolEvents.accept("matchWaybill");
        try {
            Waybill company = objectMapper.readValue(companyWaybillJson, Waybill.class);
            Waybill customer = objectMapper.readValue(customerWaybillJson, Waybill.class);
            return objectMapper.writeValueAsString(matchService.match(company, customer));
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    @Tool(description = "检索指定客户的规则片段（带 ruleId 与页来源）。返回 JSON 数组：ruleId/page/text")
    public String searchCustomerRules(@ToolParam(description = "客户ID") String customerId,
                                      @ToolParam(description = "检索关键词") String query) {
        toolEvents.accept("searchCustomerRules(" + customerId + ")");
        try {
            return objectMapper.writeValueAsString(knowledgeService.retrieveRuleHits(customerId, query));
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    @Tool(description = "读取指定客户的 Wiki 规则页全文（编译产物，含 ruleId、版本与待审冲突）")
    public String readWikiPage(@ToolParam(description = "客户ID") String customerId) {
        toolEvents.accept("readWikiPage(" + customerId + ")");
        try {
            var page = wikiService.getPage(customerId, WikiService.DEFAULT_TOPIC);
            if (page.version() == 0) {
                return error("客户 " + customerId + " 没有 Wiki 规则页");
            }
            return objectMapper.writeValueAsString(page);
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    private String error(String message) {
        try {
            return objectMapper.writeValueAsString(Map.of("error", message == null ? "未知错误" : message));
        } catch (Exception e) {
            return "{\"error\":\"结果序列化失败\"}";
        }
    }
}