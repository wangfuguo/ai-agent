package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptVerifyResult;
import com.m.aiagent.model.WikiCompileResult;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WikiServiceTest {

    @TempDir
    Path tempDir;

    private ChatClient chatClient;
    private WikiStore wikiStore;
    private WikiService service;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        wikiStore = new WikiStore(tempDir.toString(), new ObjectMapper());
        service = new WikiService(chatClient, wikiStore, new ObjectMapper());
    }

    private void stubCompile(WikiCompileResult result) {
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(WikiCompileResult.class))
                .thenReturn(result);
    }

    @Test
    void compileAssignsRuleIdsAndPersistsPage() {
        stubCompile(new WikiCompileResult(List.of(
                new WikiCompileResult.CompiledRule(null, "编号规则", "任务单号 A+8位日期+5位流水"),
                new WikiCompileResult.CompiledRule(null, "印章约定", "电子单免印章")), List.of()));

        WikiPage page = service.compileAndMerge("CUST-A", "a.txt", "碎片内容", null);

        assertThat(page.version()).isEqualTo(1);
        assertThat(page.rules()).extracting(WikiRule::ruleId).containsExactly("R001", "R002");
        assertThat(service.getPage("CUST-A", "rules")).isEqualTo(page);
    }

    @Test
    void mergeKeepsExistingIdsAndUnmentionedRules() {
        wikiStore.save(new WikiPage("CUST-A", "rules", 1, "verified", "2026-12-20T00:00:00", List.of("old.txt"),
                List.of(new WikiRule("R001", "编号规则", "旧内容", "verified", "old.txt"),
                        new WikiRule("R002", "印章约定", "电子单免印章", "verified", "old.txt")), List.of()));
        stubCompile(new WikiCompileResult(List.of(
                new WikiCompileResult.CompiledRule("R001", "编号规则", "新内容"),
                new WikiCompileResult.CompiledRule(null, "联系电话", "三个固定号码")), List.of()));

        WikiPage page = service.compileAndMerge("CUST-A", "new.txt", "碎片", null);

        assertThat(page.version()).isEqualTo(2);
        // R001 保留编号更新内容；新规则分配 R003；模型未提及的 R002 原样保留
        assertThat(page.rules()).extracting(WikiRule::ruleId).containsExactly("R001", "R003", "R002");
        assertThat(page.rules().get(0).content()).isEqualTo("新内容");
        assertThat(page.rules().get(2).content()).isEqualTo("电子单免印章");
        assertThat(page.sources()).containsExactly("old.txt", "new.txt");
    }

    @Test
    void unknownRuleIdFromModelGetsFreshId() {
        stubCompile(new WikiCompileResult(List.of(
                new WikiCompileResult.CompiledRule("R999", "幻觉编号", "内容")), List.of()));

        WikiPage page = service.compileAndMerge("CUST-A", "a.txt", "碎片", null);

        assertThat(page.rules()).extracting(WikiRule::ruleId).containsExactly("R001");
    }

    @Test
    void conflictsRecordedOnPage() {
        stubCompile(new WikiCompileResult(List.of(
                new WikiCompileResult.CompiledRule(null, "责任单位", "甲公司为责任单位")),
                List.of("责任单位：现有=甲公司，碎片=乙公司")));

        WikiPage page = service.compileAndMerge("CUST-A", "a.txt", "碎片", null);

        assertThat(page.conflicts()).containsExactly("责任单位：现有=甲公司，碎片=乙公司");
    }

    @Test
    @SuppressWarnings("unchecked")
    void legacyTextsAreFedToCompiler() {
        ArgumentCaptor<Consumer<ChatClient.PromptUserSpec>> captor =
                ArgumentCaptor.forClass((Class) Consumer.class);
        when(chatClient.prompt().user(captor.capture()).call().entity(WikiCompileResult.class))
                .thenReturn(new WikiCompileResult(List.of(), List.of()));

        service.compileAndMerge("CUST-A", "a.txt", "新碎片", List.of("遗留：BQ 开头"));

        ChatClient.PromptUserSpec userSpec = mock(ChatClient.PromptUserSpec.class, RETURNS_DEEP_STUBS);
        // 链式调用：让 text()/param() 返回自身，便于在同一 mock 上验证
        when(userSpec.text(anyString())).thenReturn(userSpec);
        when(userSpec.param(anyString(), any())).thenReturn(userSpec);
        captor.getValue().accept(userSpec);

        verify(userSpec).param("customerId", "CUST-A");
        verify(userSpec).param(eq("rawFragments"), contains("遗留：BQ 开头"));
        verify(userSpec).param(eq("rawFragments"), contains("新碎片"));
    }

    @Test
    void modelFailureIsWrapped() {
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(WikiCompileResult.class))
                .thenThrow(new RuntimeException("compile timeout"));

        assertThatThrownBy(() -> service.compileAndMerge("CUST-A", "a.txt", "碎片", null))
                .isInstanceOf(WikiCompileException.class)
                .hasMessageContaining("知识编译失败")
                .hasRootCauseMessage("compile timeout");
    }

    @Test
    void nullResultIsRejected() {
        stubCompile(null);

        assertThatThrownBy(() -> service.compileAndMerge("CUST-A", "a.txt", "碎片", null))
                .isInstanceOf(WikiCompileException.class)
                .hasMessageContaining("模型未返回规则条目");
    }

    /* ---------- 第 4 步：观察回写 → 草稿编译 → 人工审核 ---------- */

    private void seedPage() {
        wikiStore.save(new WikiPage("CUST-A", "rules", 1, "verified", "2026-12-20T00:00:00", List.of("old.txt"),
                List.of(new WikiRule("R001", "编号规则", "旧内容", "verified", "old.txt")), List.of()));
    }

    @Test
    void recordObservationAppendsSingleLine() {
        service.recordObservation("CUST-A", "input.jpg",
                new ReceiptVerifyResult(true, 0.95, "版式一致\n印章缺失不判否", List.of("抬头一致", "AQ开头")));

        List<String> observations = service.getObservations("CUST-A");
        assertThat(observations).hasSize(1);
        assertThat(observations.get(0))
                .contains("file=input.jpg")
                .contains("customerReceipt=true")
                .contains("confidence=0.95")
                .contains("版式一致 印章缺失不判否")
                .contains("features: 抬头一致; AQ开头");
    }

    @Test
    void compileDraftsResolvesTargetsAndClearsObservations() {
        seedPage();
        wikiStore.appendObservation("CUST-A", "观察1");
        stubCompile(new WikiCompileResult(List.of(
                new WikiCompileResult.CompiledRule("R001", "编号规则补充", "补充内容"),
                new WikiCompileResult.CompiledRule(null, "新约定", "全新规则"),
                new WikiCompileResult.CompiledRule("R999", "幻觉编号", "按新增处理")), List.of()));

        List<WikiDraft> drafts = service.compileDrafts("CUST-A");

        assertThat(drafts).extracting(WikiDraft::draftId).containsExactly("D001", "D002", "D003");
        assertThat(drafts.get(0).targetRuleId()).isEqualTo("R001");
        assertThat(drafts.get(1).targetRuleId()).isNull();
        assertThat(drafts.get(2).targetRuleId()).isNull();
        // 观察被消费清空；正式规则页不受草稿编译影响
        assertThat(service.getObservations("CUST-A")).isEmpty();
        assertThat(service.getPage("CUST-A", "rules").version()).isEqualTo(1);
    }

    @Test
    void compileDraftsWithoutObservationsSkipsModel() {
        assertThat(service.compileDrafts("CUST-A")).isEmpty();
        verifyNoInteractions(chatClient);
    }

    @Test
    void approveNewDraftAssignsRuleIdAndBumpsVersion() {
        seedPage();
        wikiStore.saveDrafts("CUST-A", List.of(
                new WikiDraft("D001", null, "新约定", "全新规则", "observations", "2026-12-21T10:00:00")));

        WikiPage page = service.approveDraft("CUST-A", "D001");

        assertThat(page.version()).isEqualTo(2);
        assertThat(page.rules()).extracting(WikiRule::ruleId).containsExactly("R001", "R002");
        assertThat(page.rules().get(1).content()).isEqualTo("全新规则");
        assertThat(page.sources()).contains("observations");
        assertThat(service.listDrafts("CUST-A")).isEmpty();
    }

    @Test
    void approveUpdateDraftKeepsRuleId() {
        seedPage();
        wikiStore.saveDrafts("CUST-A", List.of(
                new WikiDraft("D001", "R001", "编号规则补充", "补充后的内容", "observations", "2026-12-21T10:00:00")));

        WikiPage page = service.approveDraft("CUST-A", "D001");

        assertThat(page.version()).isEqualTo(2);
        assertThat(page.rules()).hasSize(1);
        assertThat(page.rules().get(0).ruleId()).isEqualTo("R001");
        assertThat(page.rules().get(0).content()).isEqualTo("补充后的内容");
    }

    @Test
    void approveUnknownDraftReturns404() {
        assertThatThrownBy(() -> service.approveDraft("CUST-A", "D999"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("草稿不存在");
    }

    @Test
    void rejectDraftLeavesPageUntouched() {
        seedPage();
        wikiStore.saveDrafts("CUST-A", List.of(
                new WikiDraft("D001", null, "新约定", "内容", "observations", "2026-12-21T10:00:00")));

        service.rejectDraft("CUST-A", "D001");

        assertThat(service.listDrafts("CUST-A")).isEmpty();
        assertThat(service.getPage("CUST-A", "rules").version()).isEqualTo(1);
        assertThatThrownBy(() -> service.rejectDraft("CUST-A", "D001"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void deletePageAlsoClearsObservationsAndDrafts() {
        seedPage();
        wikiStore.appendObservation("CUST-A", "观察1");
        wikiStore.saveDrafts("CUST-A", List.of(
                new WikiDraft("D001", null, "新约定", "内容", "observations", "2026-12-21T10:00:00")));

        service.deletePage("CUST-A");

        assertThat(service.getObservations("CUST-A")).isEmpty();
        assertThat(service.listDrafts("CUST-A")).isEmpty();
    }
}