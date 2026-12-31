package com.m.aiagent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.RuleHit;
import com.m.aiagent.model.WikiPage;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 客户规则知识库（RAG）：上传碎片先经 Wiki 编译 Agent 编译为结构化规则页，
 * 向量库只索引编译产物（按规则条目切块，metadata 带 customerId/page/ruleId/version）。
 * 向量库为 SimpleVectorStore（内存 + JSON 文件持久化），另维护客户→文档块ID注册表支持按客户删除。
 */
@Service
public class KnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);
    private static final Pattern CUSTOMER_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final List<String> SUPPORTED_EXTENSIONS = List.of("txt", "md");
    private static final int MAX_RULES = 3;

    private final SimpleVectorStore vectorStore;
    private final ObjectMapper objectMapper;
    private final WikiService wikiService;
    private final Path dir;
    private final Map<String, List<String>> registry = new ConcurrentHashMap<>();
    /** 遗留未编译块（metadata 无 ruleId）：首次编译时作为原始碎片喂给编译 Agent，成功后清理 */
    private final Map<String, List<Document>> legacyChunks = new ConcurrentHashMap<>();

    public KnowledgeService(EmbeddingModel embeddingModel, ObjectMapper objectMapper,
                            @Value("${knowledge.dir:data/knowledge}") String dir, WikiService wikiService) {
        this.vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        this.objectMapper = objectMapper;
        this.dir = Path.of(dir);
        this.wikiService = wikiService;
    }

    @PostConstruct
    void loadFromDisk() {
        File vectorFile = dir.resolve("vector-store.json").toFile();
        if (vectorFile.exists()) {
            vectorStore.load(vectorFile);
            captureLegacyChunks(vectorFile);
        }
        Path registryFile = dir.resolve("registry.json");
        if (Files.exists(registryFile)) {
            try {
                Map<String, List<String>> loaded = objectMapper.readValue(registryFile.toFile(),
                        new TypeReference<Map<String, List<String>>>() {
                        });
                registry.putAll(loaded);
            } catch (IOException e) {
                throw new UncheckedIOException("加载知识库注册表失败: " + registryFile, e);
            }
        }
    }

    /**
     * 文档入库：编译 Agent 合并入 Wiki 规则页 → 按规则条目重建该客户索引，返回块数。
     * 遗留未编译块随首次编译一并喂入编译 Agent，编译成功后从索引与遗留表清除。
     */
    public synchronized int ingest(String customerId, String fileName, String text) {
        validateCustomerId(customerId);
        String extension = extensionOf(fileName);
        if (!SUPPORTED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("不支持的文档格式: " + fileName + "，仅支持 txt/md");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("文档内容为空");
        }
        List<Document> legacy = legacyChunks.getOrDefault(customerId, List.of());
        WikiPage page = wikiService.compileAndMerge(customerId, fileName, text,
                legacy.stream().map(Document::getText).toList());
        List<String> extraStaleIds = legacy.stream().map(Document::getId).toList();
        int chunks = rebuildIndex(customerId, page, fileName, extraStaleIds);
        legacyChunks.remove(customerId);
        return chunks;
    }

    /**
     * 按当前 Wiki 规则页重建该客户向量索引（草稿审核通过后调用），返回块数。
     * 不经过编译 Agent，规则页即事实源。
     */
    public synchronized int reindex(String customerId) {
        validateCustomerId(customerId);
        WikiPage page = wikiService.getPage(customerId, WikiService.DEFAULT_TOPIC);
        if (page.version() == 0) {
            throw new IllegalArgumentException("客户 " + customerId + " 没有 Wiki 规则页，无法重建索引");
        }
        return rebuildIndex(customerId, page, String.join(",", page.sources()), List.of());
    }

    /**
     * 先建新块再删旧块：embedding 失败时回滚已加新块，旧索引与注册表保持完整可用；
     * 成功后更新注册表并持久化。
     */
    private int rebuildIndex(String customerId, WikiPage page, String fileName, List<String> extraStaleIds) {
        List<Document> chunks = page.rules().stream()
                .map(rule -> new Document("[" + rule.ruleId() + "] " + rule.title() + "\n" + rule.content(),
                        Map.of("customerId", customerId, "fileName", fileName, "page", page.topic(),
                                "ruleId", rule.ruleId(), "version", page.version())))
                .toList();
        try {
            vectorStore.add(chunks);
        } catch (Exception e) {
            // 回滚可能已部分写入的新块（Document id 预生成，delete 对不存在的 id 幂等）
            vectorStore.delete(chunks.stream().map(Document::getId).toList());
            throw e;
        }
        List<String> staleIds = new ArrayList<>(registry.getOrDefault(customerId, List.of()));
        staleIds.addAll(extraStaleIds);
        if (!staleIds.isEmpty()) {
            vectorStore.delete(staleIds);
        }
        registry.put(customerId, chunks.stream().map(Document::getId).toList());
        persist();
        return chunks.size();
    }

    /**
     * 检索客户规则（带来源引用）：customerId 过滤下推至向量库（filter 先于 topK 生效），
     * 多客户共存时不会互相挤出召回；直接取该客户最相关的最多 3 块。
     * 检索失败时降级返回空列表，不阻断核验/识别主流程。
     */
    public List<RuleHit> retrieveRuleHits(String customerId, String query) {
        try {
            List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query)
                    .topK(MAX_RULES)
                    .filterExpression(new FilterExpressionBuilder().eq("customerId", customerId).build())
                    .build());
            return hits.stream()
                    .map(doc -> new RuleHit(
                            String.valueOf(doc.getMetadata().getOrDefault("ruleId", "")),
                            String.valueOf(doc.getMetadata().getOrDefault("page", "")),
                            doc.getText()))
                    .toList();
        } catch (Exception e) {
            log.warn("客户规则检索失败，降级为空规则: {}", e.getMessage());
            return List.of();
        }
    }

    /** 检索客户规则拼接文本（含 [ruleId] 前缀，供提示词引用），无命中返回空串 */
    public String retrieveRules(String customerId, String query) {
        return retrieveRuleHits(customerId, query).stream()
                .map(RuleHit::text)
                .collect(Collectors.joining("\n---\n"));
    }

    /** 客户ID -> 文档块数，按客户ID排序 */
    public Map<String, Integer> listCustomers() {
        Map<String, Integer> result = new LinkedHashMap<>();
        registry.keySet().stream().sorted()
                .forEach(customerId -> result.put(customerId, registry.get(customerId).size()));
        return result;
    }

    public synchronized void deleteCustomer(String customerId) {
        List<String> ids = registry.remove(customerId);
        if (ids != null && !ids.isEmpty()) {
            vectorStore.delete(ids);
        }
        legacyChunks.remove(customerId);
        wikiService.deletePage(customerId);
        persist();
    }

    /** 启动时从持久化文件捕获遗留未编译块（metadata 无 ruleId），供首次编译迁移 */
    private void captureLegacyChunks(File vectorFile) {
        try {
            JsonNode root = objectMapper.readTree(vectorFile);
            root.fields().forEachRemaining(entry -> {
                JsonNode node = entry.getValue();
                JsonNode metadata = node.path("metadata");
                if (metadata.has("ruleId")) {
                    return;
                }
                String customerId = metadata.path("customerId").asText("");
                if (customerId.isEmpty()) {
                    return;
                }
                Map<String, Object> meta = objectMapper.convertValue(metadata, new TypeReference<Map<String, Object>>() {
                });
                legacyChunks.computeIfAbsent(customerId, key -> new ArrayList<>())
                        .add(new Document(entry.getKey(), node.path("text").asText(), meta));
            });
        } catch (IOException e) {
            log.warn("遗留知识块解析失败，跳过迁移: {}", e.getMessage());
        }
    }

    private void persist() {
        try {
            Files.createDirectories(dir);
            vectorStore.save(dir.resolve("vector-store.json").toFile());
            objectMapper.writeValue(dir.resolve("registry.json").toFile(), registry);
        } catch (IOException e) {
            throw new UncheckedIOException("知识库持久化失败: " + dir, e);
        }
    }

    private static void validateCustomerId(String customerId) {
        if (customerId == null || !CUSTOMER_ID_PATTERN.matcher(customerId).matches()) {
            throw new IllegalArgumentException("非法客户ID: " + customerId + "，仅允许字母/数字/下划线/中划线，长度1~64");
        }
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase();
    }
}