package com.m.aiagent.controller;

import com.m.aiagent.model.RuleHit;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import com.m.aiagent.service.KnowledgeService;
import com.m.aiagent.service.WikiService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(KnowledgeController.class)
class KnowledgeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private KnowledgeService knowledgeService;

    @MockitoBean
    private WikiService wikiService;

    @Test
    void uploadReturnsChunkCount() throws Exception {
        when(knowledgeService.ingest(eq("CUST-A"), anyString(), anyString())).thenReturn(2);
        MockMultipartFile file = new MockMultipartFile("file", "rules.md", "text/markdown",
                "回单号格式说明".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge/CUST-A").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value("CUST-A"))
                .andExpect(jsonPath("$.chunks").value(2));
    }

    @Test
    void listReturnsCustomers() throws Exception {
        when(knowledgeService.listCustomers()).thenReturn(Map.of("CUST-A", 2));

        mockMvc.perform(get("/api/knowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.CUST-A").value(2));
    }

    @Test
    void rulesRecallCarriesRuleId() throws Exception {
        when(knowledgeService.retrieveRuleHits("CUST-A", "回单号 格式"))
                .thenReturn(List.of(new RuleHit("R001", "rules", "[R001] 编号规则\n内容")));

        mockMvc.perform(get("/api/knowledge/CUST-A/rules").param("query", "回单号 格式"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ruleId").value("R001"))
                .andExpect(jsonPath("$[0].page").value("rules"));
    }

    @Test
    void wikiReturnsCompiledPage() throws Exception {
        when(wikiService.getPage("CUST-A", "rules")).thenReturn(new WikiPage("CUST-A", "rules", 2, "verified",
                "2026-12-21T10:00:00", List.of("a.txt"),
                List.of(new WikiRule("R001", "编号规则", "内容", "verified", "a.txt")), List.of()));

        mockMvc.perform(get("/api/knowledge/CUST-A/wiki"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.rules[0].ruleId").value("R001"));
    }

    @Test
    void wikiMissingReturns404() throws Exception {
        when(wikiService.getPage("CUST-A", "rules")).thenReturn(WikiPage.empty("CUST-A", "rules"));

        mockMvc.perform(get("/api/knowledge/CUST-A/wiki"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteRemovesCustomerRules() throws Exception {
        mockMvc.perform(delete("/api/knowledge/CUST-A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        verify(knowledgeService).deleteCustomer("CUST-A");
    }

    @Test
    void observationsReturnsWriteBackLines() throws Exception {
        when(wikiService.getObservations("CUST-A")).thenReturn(List.of("[2026-12-21T10:00:00] file=a.jpg | customerReceipt=true"));

        mockMvc.perform(get("/api/knowledge/CUST-A/observations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value(org.hamcrest.Matchers.containsString("customerReceipt=true")));
    }

    @Test
    void compileDraftsReturnsNewProposals() throws Exception {
        when(wikiService.compileDrafts("CUST-A")).thenReturn(List.of(
                new WikiDraft("D001", null, "新约定", "内容", "observations", "2026-12-21T10:00:00")));

        mockMvc.perform(post("/api/knowledge/CUST-A/drafts/compile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].draftId").value("D001"))
                .andExpect(jsonPath("$[0].targetRuleId").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void approveDraftMergesAndReindexes() throws Exception {
        when(wikiService.approveDraft("CUST-A", "D001")).thenReturn(new WikiPage("CUST-A", "rules", 2,
                "verified", "", List.of("observations"), List.of(), List.of()));
        when(knowledgeService.reindex("CUST-A")).thenReturn(19);

        mockMvc.perform(post("/api/knowledge/CUST-A/drafts/D001/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.chunks").value(19));
        verify(knowledgeService).reindex("CUST-A");
    }

    @Test
    void approveUnknownDraftReturns404() throws Exception {
        when(wikiService.approveDraft("CUST-A", "D999"))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "草稿不存在: D999"));

        mockMvc.perform(post("/api/knowledge/CUST-A/drafts/D999/approve"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectDraftRemovesProposal() throws Exception {
        mockMvc.perform(post("/api/knowledge/CUST-A/drafts/D001/reject"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejected").value(true));

        verify(wikiService).rejectDraft("CUST-A", "D001");
    }

    @Test
    void reindexRepairsIndexFromWikiPage() throws Exception {
        when(knowledgeService.reindex("CUST-A")).thenReturn(19);

        mockMvc.perform(post("/api/knowledge/CUST-A/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chunks").value(19));
    }
}