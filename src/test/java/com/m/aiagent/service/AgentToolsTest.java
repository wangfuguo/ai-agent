package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.MatchResult;
import com.m.aiagent.model.ReceiptExtractResult;
import com.m.aiagent.model.ReceiptVerifyResult;
import com.m.aiagent.model.RuleHit;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentToolsTest {

    private ReceiptVerifyService verifyService;
    private ReceiptExtractService extractService;
    private WaybillMatchService matchService;
    private KnowledgeService knowledgeService;
    private WikiService wikiService;
    private ChatImageStore imageStore;
    private List<String> toolEvents;
    private AgentTools tools;

    @BeforeEach
    void setUp() {
        verifyService = mock(ReceiptVerifyService.class);
        extractService = mock(ReceiptExtractService.class);
        matchService = mock(WaybillMatchService.class);
        knowledgeService = mock(KnowledgeService.class);
        wikiService = mock(WikiService.class);
        imageStore = new ChatImageStore();
        toolEvents = new ArrayList<>();
        tools = new AgentTools(verifyService, extractService, matchService, knowledgeService,
                wikiService, imageStore, new ObjectMapper(), toolEvents::add);
    }

    @Test
    void verifyReceiptReturnsJsonAndEmitsEvent() {
        String ref = imageStore.put("input.jpg", new byte[]{9});
        when(verifyService.verify(eq("yto"), eq("input.jpg"), any()))
                .thenReturn(new ReceiptVerifyResult(true, 0.9, "版式一致", List.of("抬头一致")));

        String json = tools.verifyReceipt("yto", ref);

        assertThat(json).contains("\"customerReceipt\":true").contains("抬头一致");
        assertThat(toolEvents).containsExactly("verifyReceipt(yto)");
    }

    @Test
    void verifyReceiptMissingRefReturnsError() {
        String json = tools.verifyReceipt("yto", "no-such-ref");

        assertThat(json).contains("\"error\"").contains("图片引用不存在");
    }

    @Test
    void verifyReceiptServiceFailureWrappedAsError() {
        String ref = imageStore.put("input.jpg", new byte[]{9});
        when(verifyService.verify(anyString(), anyString(), any()))
                .thenThrow(new ReceiptVerifyException("回单核验失败：模型超时", new RuntimeException()));

        String json = tools.verifyReceipt("yto", ref);

        assertThat(json).contains("\"error\"").contains("模型超时");
    }

    @Test
    void extractReceiptReturnsJson() {
        String ref = imageStore.put("input.jpg", new byte[]{9});
        when(extractService.extract(eq("yto"), eq("input.jpg"), any()))
                .thenReturn(new ReceiptExtractResult("HD001", "YT001", "圆通", "2026-12-01", 0.93, "右上角"));

        String json = tools.extractReceipt("yto", ref);

        assertThat(json).contains("\"receiptNo\":\"HD001\"").contains("\"waybillNo\":\"YT001\"");
        assertThat(toolEvents).containsExactly("extractReceipt(yto)");
    }

    @Test
    void matchWaybillParsesJsonAndReturnsResult() {
        when(matchService.match(any(), any()))
                .thenReturn(new MatchResult(true, 0.95, "关键字段一致", List.of()));
        String company = "{\"waybillNo\":\"C001\",\"shipperName\":\"华为\"}";
        String customer = "{\"waybillNo\":\"K999\",\"shipperName\":\"华为技术\"}";

        String json = tools.matchWaybill(company, customer);

        assertThat(json).contains("\"sameWaybill\":true").contains("关键字段一致");
        assertThat(toolEvents).containsExactly("matchWaybill");
    }

    @Test
    void matchWaybillInvalidJsonReturnsError() {
        String json = tools.matchWaybill("not-json", "{}");

        assertThat(json).contains("\"error\"");
    }

    @Test
    void searchCustomerRulesReturnsHits() {
        when(knowledgeService.retrieveRuleHits("yto", "回单号"))
                .thenReturn(List.of(new RuleHit("R014", "rules", "[R014] 回单号格式")));

        String json = tools.searchCustomerRules("yto", "回单号");

        assertThat(json).contains("\"ruleId\":\"R014\"").contains("\"page\":\"rules\"");
        assertThat(toolEvents).containsExactly("searchCustomerRules(yto)");
    }

    @Test
    void readWikiPageReturnsPageJson() {
        WikiPage page = new WikiPage("yto", "rules", 1, "verified", "2026-12-21T10:00:00",
                List.of("yto-rules.md"), List.of(new WikiRule("R001", "标题", "内容", "verified", "yto-rules.md")),
                List.of());
        when(wikiService.getPage("yto", WikiService.DEFAULT_TOPIC)).thenReturn(page);

        String json = tools.readWikiPage("yto");

        assertThat(json).contains("\"version\":1").contains("\"ruleId\":\"R001\"");
    }

    @Test
    void readWikiPageMissingReturnsError() {
        when(wikiService.getPage("unknown", WikiService.DEFAULT_TOPIC))
                .thenReturn(WikiPage.empty("unknown", "rules"));

        String json = tools.readWikiPage("unknown");

        assertThat(json).contains("\"error\"").contains("没有 Wiki 规则页");
    }
}