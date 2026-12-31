package com.m.aiagent.controller;

import com.m.aiagent.model.EnterpriseDoc;
import com.m.aiagent.model.KnowledgeHit;
import com.m.aiagent.service.EnterpriseDocumentParser;
import com.m.aiagent.service.EnterpriseKnowledgeException;
import com.m.aiagent.service.EnterpriseKnowledgeService;
import com.m.aiagent.service.EnterpriseQaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EnterpriseKnowledgeController.class)
class EnterpriseKnowledgeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EnterpriseKnowledgeService knowledgeService;

    @MockitoBean
    private EnterpriseDocumentParser documentParser;

    @MockitoBean
    private EnterpriseQaService qaService;

    private static EnterpriseDoc doc(String docId, String title, String sourceType) {
        return new EnterpriseDoc(docId, title, sourceType, "origin", 2, "2026-12-25T10:00:00Z");
    }

    @Test
    void uploadParsesAndIngests() throws Exception {
        when(documentParser.parseFile(eq("handbook.pdf"), any())).thenReturn("年假规定");
        when(knowledgeService.ingest("handbook.pdf", "file", "handbook.pdf", "年假规定"))
                .thenReturn(doc("D1", "handbook.pdf", "file"));
        MockMultipartFile file = new MockMultipartFile("file", "handbook.pdf", "application/pdf",
                "pdf bytes".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/enterprise-knowledge/documents").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docId").value("D1"))
                .andExpect(jsonPath("$.chunks").value(2));
    }

    @Test
    void uploadEmptyFileReturns400() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]);

        mockMvc.perform(multipart("/api/enterprise-knowledge/documents").file(file))
                .andExpect(status().isBadRequest());
    }

    @Test
    void urlIngestFallsBackToPageTitle() throws Exception {
        when(documentParser.fetchUrl("https://example.com/rules"))
                .thenReturn(new EnterpriseDocumentParser.ParsedPage("公司制度页", "制度正文"));
        when(knowledgeService.ingest("公司制度页", "url", "https://example.com/rules", "制度正文"))
                .thenReturn(doc("D2", "公司制度页", "url"));

        mockMvc.perform(post("/api/enterprise-knowledge/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/rules\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docId").value("D2"));
    }

    @Test
    void urlFetchFailureReturns502() throws Exception {
        when(documentParser.fetchUrl(anyString()))
                .thenThrow(new EnterpriseKnowledgeException("网页抓取失败: https://example.com，HTTP 404"));

        mockMvc.perform(post("/api/enterprise-knowledge/urls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("网页抓取失败")));
    }

    @Test
    void entryIngestTrimsTitle() throws Exception {
        when(knowledgeService.ingest("年假规定", "entry", "在线条目", "满一年5天"))
                .thenReturn(doc("D3", "年假规定", "entry"));

        mockMvc.perform(post("/api/enterprise-knowledge/entries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\" 年假规定 \",\"content\":\"满一年5天\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceType").value("entry"));
    }

    @Test
    void entryWithoutTitleReturns400() throws Exception {
        mockMvc.perform(post("/api/enterprise-knowledge/entries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\" \",\"content\":\"正文\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listReturnsDocuments() throws Exception {
        when(knowledgeService.listDocuments()).thenReturn(List.of(doc("D1", "员工手册", "file")));

        mockMvc.perform(get("/api/enterprise-knowledge/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].docId").value("D1"))
                .andExpect(jsonPath("$[0].title").value("员工手册"));
    }

    @Test
    void deleteRemovesDocument() throws Exception {
        mockMvc.perform(delete("/api/enterprise-knowledge/documents/D1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        verify(knowledgeService).deleteDocument("D1");
    }

    @Test
    void searchReturnsHits() throws Exception {
        when(knowledgeService.search("年假")).thenReturn(List.of(new KnowledgeHit("D1", "员工手册", "file", "年假5天")));

        mockMvc.perform(get("/api/enterprise-knowledge/search").param("query", "年假"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].docId").value("D1"));
    }

    @Test
    void searchBlankQueryReturns400() throws Exception {
        mockMvc.perform(get("/api/enterprise-knowledge/search").param("query", " "))
                .andExpect(status().isBadRequest());
    }

    @Test
    void chatStreamsSseEvents() throws Exception {
        when(qaService.chat("年假有几天", "conv-1")).thenReturn(Flux.just(
                ServerSentEvent.<String>builder().event("sources").data("[]").build(),
                ServerSentEvent.<String>builder().event("delta").data("年假5天").build()));

        mockMvc.perform(asyncDispatch(mockMvc.perform(post("/api/enterprise-knowledge/chat")
                        .param("message", "年假有几天")
                        .param("conversationId", "conv-1"))
                .andExpect(request().asyncStarted())
                .andReturn()))
                .andExpect(status().isOk())
                // MockMvc 响应默认 ISO-8859-1，中文正文不做断言，只验证事件序列
                .andExpect(content().string(org.hamcrest.Matchers.containsString("event:sources")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("event:delta")));
    }

    @Test
    void chatWithoutConversationIdReturns400() throws Exception {
        mockMvc.perform(post("/api/enterprise-knowledge/chat").param("message", "你好"))
                .andExpect(status().isBadRequest());
    }
}