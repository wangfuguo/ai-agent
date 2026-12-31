package com.m.aiagent.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptVerifyResult;
import com.m.aiagent.model.WikiCompileResult;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wiki 编译服务：原始碎片 + 现有编译产物 → 编译 Agent 合并 → 结构化规则页落盘。
 * 合并兜底：模型遗漏的现有规则原样保留；未知 ruleId 一律按新规则分配编号，防幻觉编号污染。
 */
@Service
public class WikiService {

    public static final String DEFAULT_TOPIC = "rules";

    private static final String USER_TEMPLATE = """
            客户「{customerId}」，来源文档：{fileName}。
            【现有规则（编译产物，带 ruleId）】
            {existingRules}
            【原始碎片（待编译，可能含遗留原文）】
            {rawFragments}
            """;

    private static final String DRAFT_TEMPLATE = """
            客户「{customerId}」。以下是核验结论沉淀的观察记录，请提炼为规则提案（草稿）：
            1. 只输出观察记录中真正新增、且现有规则未覆盖的约定；严禁复述、改写或汇总现有规则。
            2. 能实质补充某条现有规则的，ruleId 填该规则编号，content 只写补充部分；
               全新约定 ruleId 填 null；与现有规则矛盾时照样输出提案，并在 content 中写明冲突点供人工仲裁。
            3. 观察记录均已被现有规则覆盖时，返回空的 rules 数组，不要硬凑提案。
            【现有规则（编译产物，带 ruleId）】
            {existingRules}
            【观察记录（核验结论回写）】
            {observations}
            """;

    private static final String OBSERVATION_SOURCE = "observations";

    private final ChatClient chatClient;
    private final WikiStore wikiStore;
    private final ObjectMapper objectMapper;

    public WikiService(ChatClient wikiCompileChatClient, WikiStore wikiStore, ObjectMapper objectMapper) {
        this.chatClient = wikiCompileChatClient;
        this.wikiStore = wikiStore;
        this.objectMapper = objectMapper;
    }

    public WikiPage getPage(String customerId, String topic) {
        return wikiStore.load(customerId, topic);
    }

    /**
     * 编译并合并入默认主题页：legacyTexts 为遗留未编译块原文（首次迁移时传入），编译成功后由调用方清理。
     */
    public synchronized WikiPage compileAndMerge(String customerId, String fileName, String rawText,
                                                 List<String> legacyTexts) {
        WikiPage existing = wikiStore.load(customerId, DEFAULT_TOPIC);
        String fragments = legacyTexts == null || legacyTexts.isEmpty() ? rawText
                : rawText + "\n【遗留原始规则】\n" + String.join("\n---\n", legacyTexts);
        WikiCompileResult compiled;
        try {
            String existingJson = objectMapper.writeValueAsString(existing.rules().stream()
                    .map(rule -> Map.of("ruleId", rule.ruleId(), "title", rule.title(), "content", rule.content()))
                    .toList());
            compiled = chatClient.prompt()
                    .user(u -> u.text(USER_TEMPLATE)
                            .param("customerId", customerId)
                            .param("fileName", fileName)
                            .param("existingRules", existingJson)
                            .param("rawFragments", fragments))
                    .call()
                    .entity(WikiCompileResult.class);
        } catch (JsonProcessingException e) {
            throw new WikiCompileException("知识编译失败：现有规则序列化失败", e);
        } catch (Exception e) {
            throw new WikiCompileException("知识编译失败：" + e.getMessage(), e);
        }
        if (compiled == null || compiled.rules() == null) {
            throw new WikiCompileException("知识编译失败：模型未返回规则条目", null);
        }
        WikiPage merged = merge(existing, compiled, fileName);
        wikiStore.save(merged);
        return merged;
    }

    public synchronized void deletePage(String customerId) {
        wikiStore.delete(customerId, DEFAULT_TOPIC);
        wikiStore.clearObservations(customerId);
        wikiStore.saveDrafts(customerId, List.of());
    }

    /**
     * 核验结论回写为观察记录（单行追加，压缩换行）。只沉淀素材，不动正式规则与向量索引；
     * 调用方负责兜底异常，回写失败不得阻断核验主流程。
     */
    public void recordObservation(String customerId, String fileName, ReceiptVerifyResult result) {
        String reason = result.reason() == null ? "" : result.reason().replaceAll("\\s+", " ");
        String features = result.matchedFeatures() == null ? "" : String.join("; ", result.matchedFeatures());
        String line = "[" + now() + "] file=" + fileName
                + " | customerReceipt=" + result.customerReceipt()
                + " confidence=" + result.confidence()
                + " | " + reason
                + (features.isEmpty() ? "" : " | features: " + features);
        wikiStore.appendObservation(customerId, line);
    }

    public List<String> getObservations(String customerId) {
        return wikiStore.loadObservations(customerId);
    }

    public List<WikiDraft> listDrafts(String customerId) {
        return wikiStore.loadDrafts(customerId);
    }

    /**
     * 观察记录 → 编译 Agent 提炼 → 草稿（追加到待审列表，不触碰正式规则页）。
     * 编译成功后清空观察记录，避免重复编译；无观察记录时直接返回空列表不调模型。
     */
    public synchronized List<WikiDraft> compileDrafts(String customerId) {
        List<String> observations = wikiStore.loadObservations(customerId);
        if (observations.isEmpty()) {
            return List.of();
        }
        WikiPage existing = wikiStore.load(customerId, DEFAULT_TOPIC);
        WikiCompileResult compiled;
        try {
            String existingJson = objectMapper.writeValueAsString(existing.rules().stream()
                    .map(rule -> Map.of("ruleId", rule.ruleId(), "title", rule.title(), "content", rule.content()))
                    .toList());
            compiled = chatClient.prompt()
                    .user(u -> u.text(DRAFT_TEMPLATE)
                            .param("customerId", customerId)
                            .param("existingRules", existingJson)
                            .param("observations", String.join("\n", observations)))
                    .call()
                    .entity(WikiCompileResult.class);
        } catch (JsonProcessingException e) {
            throw new WikiCompileException("草稿编译失败：现有规则序列化失败", e);
        } catch (Exception e) {
            throw new WikiCompileException("草稿编译失败：" + e.getMessage(), e);
        }
        if (compiled == null || compiled.rules() == null) {
            throw new WikiCompileException("草稿编译失败：模型未返回规则条目", null);
        }
        List<WikiDraft> drafts = new ArrayList<>(wikiStore.loadDrafts(customerId));
        int nextSeq = drafts.stream()
                .mapToInt(d -> Integer.parseInt(d.draftId().substring(1)) + 1)
                .max().orElse(1);
        Set<String> knownRuleIds = new HashSet<>();
        existing.rules().forEach(rule -> knownRuleIds.add(rule.ruleId()));
        List<WikiDraft> added = new ArrayList<>();
        for (WikiCompileResult.CompiledRule cr : compiled.rules()) {
            if (cr == null || cr.content() == null || cr.content().isBlank()) {
                continue;
            }
            String title = cr.title() == null || cr.title().isBlank() ? "未命名规则" : cr.title();
            // 幻觉编号一律按新增提案处理，审核合入时再分配正式编号
            String target = cr.ruleId() != null && knownRuleIds.contains(cr.ruleId()) ? cr.ruleId() : null;
            WikiDraft draft = new WikiDraft(String.format("D%03d", nextSeq++), target, title,
                    cr.content(), OBSERVATION_SOURCE, now());
            drafts.add(draft);
            added.add(draft);
        }
        wikiStore.saveDrafts(customerId, drafts);
        wikiStore.clearObservations(customerId);
        return added;
    }

    /**
     * 审核通过：草稿合入正式规则页（更新型保留 ruleId，新增型分配新编号），version+1，
     * 草稿从待审列表移除。向量索引重建由调用方（KnowledgeService.reindex）完成。
     */
    public synchronized WikiPage approveDraft(String customerId, String draftId) {
        List<WikiDraft> drafts = new ArrayList<>(wikiStore.loadDrafts(customerId));
        WikiDraft draft = drafts.stream().filter(d -> d.draftId().equals(draftId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "草稿不存在: " + draftId));
        WikiPage existing = wikiStore.load(customerId, DEFAULT_TOPIC);
        List<WikiRule> rules = new ArrayList<>();
        int nextSeq = 1;
        boolean updated = false;
        for (WikiRule rule : existing.rules()) {
            nextSeq = Math.max(nextSeq, Integer.parseInt(rule.ruleId().substring(1)) + 1);
            if (draft.targetRuleId() != null && rule.ruleId().equals(draft.targetRuleId())) {
                rules.add(new WikiRule(rule.ruleId(), draft.title(), draft.content(), rule.status(), draft.source()));
                updated = true;
            } else {
                rules.add(rule);
            }
        }
        if (!updated) {
            rules.add(new WikiRule(String.format("R%03d", nextSeq), draft.title(), draft.content(),
                    "verified", draft.source()));
        }
        List<String> sources = new ArrayList<>(existing.sources());
        if (!sources.contains(draft.source())) {
            sources.add(draft.source());
        }
        WikiPage merged = new WikiPage(customerId, existing.topic().isEmpty() ? DEFAULT_TOPIC : existing.topic(),
                existing.version() + 1, existing.status(), now(), sources, rules, existing.conflicts());
        wikiStore.save(merged);
        drafts.remove(draft);
        wikiStore.saveDrafts(customerId, drafts);
        return merged;
    }

    /** 审核驳回：仅移除草稿，正式规则页不受影响 */
    public synchronized void rejectDraft(String customerId, String draftId) {
        List<WikiDraft> drafts = new ArrayList<>(wikiStore.loadDrafts(customerId));
        boolean removed = drafts.removeIf(d -> d.draftId().equals(draftId));
        if (!removed) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "草稿不存在: " + draftId);
        }
        wikiStore.saveDrafts(customerId, drafts);
    }

    private static String now() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private WikiPage merge(WikiPage existing, WikiCompileResult compiled, String fileName) {
        Map<String, WikiRule> byId = new LinkedHashMap<>();
        int nextSeq = 1;
        for (WikiRule rule : existing.rules()) {
            byId.put(rule.ruleId(), rule);
            nextSeq = Math.max(nextSeq, Integer.parseInt(rule.ruleId().substring(1)) + 1);
        }
        List<WikiRule> merged = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (WikiCompileResult.CompiledRule cr : compiled.rules()) {
            if (cr == null || cr.content() == null || cr.content().isBlank()) {
                continue;
            }
            String title = cr.title() == null || cr.title().isBlank() ? "未命名规则" : cr.title();
            WikiRule old = cr.ruleId() == null ? null : byId.get(cr.ruleId());
            if (old != null) {
                merged.add(new WikiRule(old.ruleId(), title, cr.content(), old.status(), fileName));
                seen.add(old.ruleId());
            } else {
                merged.add(new WikiRule(String.format("R%03d", nextSeq++), title, cr.content(), "verified", fileName));
            }
        }
        // 模型未提及的现有规则原样保留，防止编译丢知识
        for (WikiRule rule : existing.rules()) {
            if (!seen.contains(rule.ruleId())) {
                merged.add(rule);
            }
        }
        List<String> sources = new ArrayList<>(existing.sources());
        if (!sources.contains(fileName)) {
            sources.add(fileName);
        }
        List<String> conflicts = compiled.conflicts() == null ? List.of() : compiled.conflicts();
        return new WikiPage(existing.customerId(), existing.topic(), existing.version() + 1, existing.status(),
                LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(), sources, merged, conflicts);
    }
}