package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.RuleHit;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeServiceTest {

    @TempDir
    Path tempDir;

    private EmbeddingModel embeddingModel;
    private WikiService wikiService;

    /**
     * 确定性假向量：按关键词出现次数构造 4 维向量，保证余弦相似度可预测。
     */
    private static float[] fakeVector(String text) {
        String[] keywords = {"回单号", "印章", "格式", "无关"};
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
        wikiService = mock(WikiService.class);
        // 默认编译桩：原文作为单条规则 R001 入页
        when(wikiService.compileAndMerge(anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String customerId = inv.getArgument(0);
                    String fileName = inv.getArgument(1);
                    String content = inv.getArgument(2);
                    return new WikiPage(customerId, "rules", 1, "verified", "", List.of(fileName),
                            List.of(new WikiRule("R001", "规则", content, "verified", fileName)), List.of());
                });
    }

    private KnowledgeService newService() {
        KnowledgeService service = new KnowledgeService(embeddingModel, new ObjectMapper(),
                tempDir.toString(), wikiService);
        service.loadFromDisk();
        return service;
    }

    @Test
    void ingestAndRetrieveOnlyOwnCustomerRules() {
        KnowledgeService service = newService();
        assertThat(service.ingest("CUST-A", "rules.md", "CUST-A 回单号格式：HD+日期+3位流水")).isEqualTo(1);
        service.ingest("CUST-B", "rules.txt", "CUST-B 回单右下角必须有红色圆形印章");

        String rulesA = service.retrieveRules("CUST-A", "回单号 格式");
        assertThat(rulesA).contains("HD+日期+3位流水").doesNotContain("CUST-B");

        String rulesB = service.retrieveRules("CUST-B", "印章 核验");
        assertThat(rulesB).contains("红色圆形印章").doesNotContain("CUST-A");

        assertThat(service.retrieveRules("UNKNOWN", "回单号")).isEmpty();
        assertThat(service.listCustomers()).containsExactly(
                java.util.Map.entry("CUST-A", 1), java.util.Map.entry("CUST-B", 1));
    }

    @Test
    void deleteCustomerRemovesRules() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "rules.md", "回单号格式说明");

        service.deleteCustomer("CUST-A");

        assertThat(service.retrieveRules("CUST-A", "回单号")).isEmpty();
        assertThat(service.listCustomers()).isEmpty();
    }

    @Test
    void reloadsFromDisk() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "rules.md", "CUST-A 回单号格式：HD+日期+3位流水");

        // 模拟重启：新实例从同一目录重建
        KnowledgeService reloaded = newService();
        assertThat(reloaded.listCustomers()).containsEntry("CUST-A", 1);
        assertThat(reloaded.retrieveRules("CUST-A", "回单号 格式")).contains("HD+日期+3位流水");
    }

    @Test
    void rejectsInvalidInput() {
        KnowledgeService service = newService();

        assertThatThrownBy(() -> service.ingest("../etc", "a.txt", "内容"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("非法客户ID");
        assertThatThrownBy(() -> service.ingest("CUST-A", "a.pdf", "内容"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持的文档格式");
        assertThatThrownBy(() -> service.ingest("CUST-A", "a.txt", "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("文档内容为空");
    }

    @Test
    void retrievalFailureDegradesToEmpty() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "rules.md", "回单号格式说明");
        when(embeddingModel.embed(anyString())).thenThrow(new RuntimeException("embedding down"));

        assertThat(service.retrieveRules("CUST-A", "回单号")).isEmpty();
    }

    @Test
    void retrieveRuleHitsCarryRuleIdAndPage() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "rules.md", "回单号格式：HD+日期+3位流水");

        List<RuleHit> hits = service.retrieveRuleHits("CUST-A", "回单号 格式");

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).ruleId()).isEqualTo("R001");
        assertThat(hits.get(0).page()).isEqualTo("rules");
        assertThat(hits.get(0).text()).contains("[R001]").contains("HD+日期+3位流水");
    }

    @Test
    void reingestReplacesCustomerIndex() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "old.md", "旧规则甲内容");
        when(wikiService.compileAndMerge(anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> new WikiPage("CUST-A", "rules", 2, "verified", "", List.of("new.md"),
                        List.of(new WikiRule("R001", "规则", "新规则乙内容", "verified", "new.md")), List.of()));

        assertThat(service.ingest("CUST-A", "new.md", "新规则乙内容")).isEqualTo(1);

        assertThat(service.listCustomers()).containsEntry("CUST-A", 1);
        assertThat(service.retrieveRules("CUST-A", "规则"))
                .contains("新规则乙内容").doesNotContain("旧规则甲内容");
    }

    @Test
    @SuppressWarnings("unchecked")
    void legacyChunksMigratedIntoFirstCompile() throws Exception {
        // 预置遗留向量文件（metadata 无 ruleId），模拟改造前的旧索引
        Map<String, Object> legacy = Map.of("legacy-1", Map.of(
                "text", "遗留：车铅号 BQ 开头",
                "metadata", Map.of("customerId", "CUST-A", "fileName", "old.txt"),
                "embedding", new float[]{1f, 0.01f, 0.01f, 0.01f}));
        new ObjectMapper().writeValue(tempDir.resolve("vector-store.json").toFile(), legacy);
        KnowledgeService service = newService();

        service.ingest("CUST-A", "new.md", "新碎片");

        ArgumentCaptor<List<String>> legacyCaptor = ArgumentCaptor.forClass((Class) List.class);
        verify(wikiService).compileAndMerge(eq("CUST-A"), eq("new.md"), eq("新碎片"), legacyCaptor.capture());
        assertThat(legacyCaptor.getValue()).containsExactly("遗留：车铅号 BQ 开头");
        // 遗留块已从索引清除，召回只含编译产物
        assertThat(service.retrieveRules("CUST-A", "车铅号")).doesNotContain("遗留：");
    }

    @Test
    void customerFilterPushdownPreventsCrowdOut() {
        KnowledgeService service = newService();
        // A 仅 1 条弱匹配规则；B 有 10 条强匹配规则：旧的全局 topK=8 会把 A 挤出召回
        service.ingest("CUST-A", "a.md", "回单号说明甲");
        when(wikiService.compileAndMerge(eq("CUST-B"), anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String fileName = inv.getArgument(1);
                    List<WikiRule> rules = new java.util.ArrayList<>();
                    for (int i = 0; i < 10; i++) {
                        rules.add(new WikiRule(String.format("R%03d", i + 1), "规则" + i,
                                "回单号 格式 印章 无关 乙" + i, "verified", fileName));
                    }
                    return new WikiPage("CUST-B", "rules", 1, "verified", "", List.of(fileName), rules, List.of());
                });
        service.ingest("CUST-B", "b.md", "回单号 格式 印章 无关 乙");

        List<RuleHit> hitsA = service.retrieveRuleHits("CUST-A", "回单号 格式 印章");
        assertThat(hitsA).hasSize(1);
        assertThat(hitsA.get(0).text()).contains("甲").doesNotContain("乙");

        List<RuleHit> hitsB = service.retrieveRuleHits("CUST-B", "回单号 格式 印章");
        assertThat(hitsB).hasSize(3);
        assertThat(hitsB).allSatisfy(hit -> assertThat(hit.text()).contains("乙").doesNotContain("甲"));
    }

    @Test
    void deleteCustomerAlsoDeletesWikiPage() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "rules.md", "回单号格式说明");

        service.deleteCustomer("CUST-A");

        verify(wikiService).deletePage("CUST-A");
    }

    @Test
    void reindexRebuildsIndexFromWikiPage() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "old.md", "旧规则甲内容");
        // 模拟草稿审核通过后的规则页：R001 更新 + R002 新增
        when(wikiService.getPage("CUST-A", "rules")).thenReturn(new WikiPage("CUST-A", "rules", 2,
                "verified", "", List.of("old.md", "observations"),
                List.of(new WikiRule("R001", "规则", "回单号格式更新乙", "verified", "old.md"),
                        new WikiRule("R002", "新约定", "印章豁免新约定丙", "verified", "observations")), List.of()));

        assertThat(service.reindex("CUST-A")).isEqualTo(2);

        assertThat(service.listCustomers()).containsEntry("CUST-A", 2);
        assertThat(service.retrieveRules("CUST-A", "回单号 格式"))
                .contains("回单号格式更新乙").doesNotContain("旧规则甲内容");
        assertThat(service.retrieveRuleHits("CUST-A", "印章"))
                .anySatisfy(hit -> assertThat(hit.ruleId()).isEqualTo("R002"));
    }

    @Test
    void reindexWithoutWikiPageRejected() {
        KnowledgeService service = newService();
        when(wikiService.getPage("CUST-A", "rules")).thenReturn(WikiPage.empty("CUST-A", "rules"));

        assertThatThrownBy(() -> service.reindex("CUST-A"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("没有 Wiki 规则页");
    }

    @Test
    void reindexEmbeddingFailureKeepsOldIndexIntact() {
        KnowledgeService service = newService();
        service.ingest("CUST-A", "old.md", "回单号格式旧规则甲");
        when(wikiService.getPage("CUST-A", "rules")).thenReturn(new WikiPage("CUST-A", "rules", 2,
                "verified", "", List.of("observations"),
                List.of(new WikiRule("R001", "规则", "回单号格式新规则乙", "verified", "observations")), List.of()));
        // 重建时 embedding 网络故障
        when(embeddingModel.embed(any(Document.class))).thenThrow(new RuntimeException("embedding timeout"));

        assertThatThrownBy(() -> service.reindex("CUST-A"))
                .hasMessageContaining("embedding timeout");

        // 旧索引与注册表完整可用，无孤儿新块混入召回
        assertThat(service.listCustomers()).containsEntry("CUST-A", 1);
        assertThat(service.retrieveRules("CUST-A", "回单号 格式"))
                .contains("回单号格式旧规则甲").doesNotContain("回单号格式新规则乙");
    }
}