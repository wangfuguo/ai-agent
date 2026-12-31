package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.EnterpriseDoc;
import com.m.aiagent.model.KnowledgeHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EnterpriseKnowledgeServiceTest {

    @TempDir
    Path tempDir;

    private EmbeddingModel embeddingModel;

    /** 确定性假向量：按关键词出现构造 4 维向量，保证余弦相似度可预测 */
    private static float[] fakeVector(String text) {
        String[] keywords = {"年假", "报销", "印章", "无关"};
        float[] vector = new float[4];
        for (int i = 0; i < keywords.length; i++) {
            vector[i] = text.contains(keywords[i]) ? 1f : 0.01f;
        }
        return vector;
    }

    @BeforeEach
    void setUp() {
        embeddingModel = mock(EmbeddingModel.class);
        when(embeddingModel.embed(any(Document.class)))
                .thenAnswer(inv -> fakeVector(((Document) inv.getArgument(0)).getText()));
        when(embeddingModel.embed(anyString()))
                .thenAnswer(inv -> fakeVector(inv.getArgument(0)));
    }

    private EnterpriseKnowledgeService newService() {
        EnterpriseKnowledgeService service = new EnterpriseKnowledgeService(embeddingModel,
                new ObjectMapper(), tempDir.toString());
        service.loadFromDisk();
        return service;
    }

    @Test
    void ingestAndSearchCarrySources() {
        EnterpriseKnowledgeService service = newService();
        EnterpriseDoc doc = service.ingest("员工手册", "file", "handbook.pdf", "员工年假规定：入职满一年享年假5天");

        assertThat(doc.docId()).isNotBlank();
        assertThat(doc.chunks()).isGreaterThanOrEqualTo(1);
        assertThat(doc.sourceType()).isEqualTo("file");

        List<KnowledgeHit> hits = service.search("年假有几天");
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).docId()).isEqualTo(doc.docId());
        assertThat(hits.get(0).title()).isEqualTo("员工手册");
        assertThat(hits.get(0).text()).contains("年假5天");
    }

    @Test
    void searchRanksRelevantDocFirstAcrossSources() {
        EnterpriseKnowledgeService service = newService();
        service.ingest("员工手册", "file", "handbook.pdf", "员工年假规定：入职满一年享年假5天");
        service.ingest("财务制度", "entry", "在线条目", "差旅报销须在次月10日前提交发票");

        assertThat(service.search("年假").get(0).title()).isEqualTo("员工手册");
        assertThat(service.search("报销 发票").get(0).title()).isEqualTo("财务制度");
    }

    @Test
    void listDocumentsSortedByCreatedAtDesc() {
        EnterpriseKnowledgeService service = newService();
        EnterpriseDoc first = service.ingest("旧文档", "file", "a.txt", "年假旧规定");
        EnterpriseDoc second = service.ingest("新文档", "url", "https://example.com", "报销新规定");

        List<EnterpriseDoc> docs = service.listDocuments();
        assertThat(docs).hasSize(2);
        assertThat(docs.get(0).docId()).isEqualTo(second.docId());
        assertThat(docs.get(1).docId()).isEqualTo(first.docId());
    }

    @Test
    void deleteDocumentRemovesChunks() {
        EnterpriseKnowledgeService service = newService();
        EnterpriseDoc doc = service.ingest("员工手册", "file", "a.txt", "员工年假规定：入职满一年享年假5天");
        service.ingest("财务制度", "entry", "在线条目", "差旅报销须在次月10日前提交发票");

        service.deleteDocument(doc.docId());

        assertThat(service.listDocuments()).hasSize(1);
        assertThat(service.search("年假")).noneSatisfy(hit ->
                assertThat(hit.docId()).isEqualTo(doc.docId()));
    }

    @Test
    void reloadsFromDisk() {
        EnterpriseKnowledgeService service = newService();
        EnterpriseDoc doc = service.ingest("员工手册", "file", "a.txt", "员工年假规定：入职满一年享年假5天");

        // 模拟重启：新实例从同一目录重建
        EnterpriseKnowledgeService reloaded = newService();
        assertThat(reloaded.listDocuments()).extracting(EnterpriseDoc::docId).containsExactly(doc.docId());
        assertThat(reloaded.search("年假").get(0).text()).contains("年假5天");
    }

    @Test
    void rejectsInvalidInput() {
        EnterpriseKnowledgeService service = newService();

        assertThatThrownBy(() -> service.ingest("  ", "file", "a.txt", "内容"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("标题不能为空");
        assertThatThrownBy(() -> service.ingest("标题", "file", "a.txt", "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("文档内容为空");
    }

    @Test
    void searchFailureDegradesToEmpty() {
        EnterpriseKnowledgeService service = newService();
        service.ingest("员工手册", "file", "a.txt", "员工年假规定");
        when(embeddingModel.embed(anyString())).thenThrow(new RuntimeException("embedding down"));

        assertThat(service.search("年假")).isEmpty();
    }

    @Test
    void ingestEmbeddingFailureKeepsStoreIntact() {
        EnterpriseKnowledgeService service = newService();
        EnterpriseDoc existing = service.ingest("员工手册", "file", "a.txt", "员工年假规定：入职满一年享年假5天");
        when(embeddingModel.embed(any(Document.class))).thenThrow(new RuntimeException("embedding timeout"));

        assertThatThrownBy(() -> service.ingest("财务制度", "entry", "在线条目", "差旅报销新规定"))
                .hasMessageContaining("embedding timeout");

        // 注册表与旧索引完整可用，无孤儿新块混入召回
        assertThat(service.listDocuments()).extracting(EnterpriseDoc::docId).containsExactly(existing.docId());
        assertThat(service.search("报销")).noneSatisfy(hit ->
                assertThat(hit.text()).contains("差旅报销新规定"));
    }
}