package com.m.aiagent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.EnterpriseDoc;
import com.m.aiagent.model.KnowledgeHit;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 企业知识库（RAG）：单一企业库，与客户规则库（KnowledgeService）完全独立。
 * 文档纯文本经 TokenTextSplitter 切块入 SimpleVectorStore（内存 + JSON 持久化），
 * metadata 带 docId/title/sourceType/chunkIndex；注册表记录文档元信息与块ID支持按文档删除。
 */
@Service
public class EnterpriseKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(EnterpriseKnowledgeService.class);
    private static final int TOP_K = 5;

    private final SimpleVectorStore vectorStore;
    private final ObjectMapper objectMapper;
    private final Path dir;
    private final TokenTextSplitter splitter = TokenTextSplitter.builder()
            .withChunkSize(500)
            .withMinChunkSizeChars(200)
            // 短 FAQ 条目也要保留，最小长度降到 1 字符
            .withMinChunkLengthToEmbed(1)
            .withMaxNumChunks(1000)
            .withKeepSeparator(true)
            .build();
    /** docId -> 文档元信息 + 块ID列表 */
    private final Map<String, StoredDoc> registry = new ConcurrentHashMap<>();

    /** 注册表持久化结构 */
    record StoredDoc(EnterpriseDoc doc, List<String> chunkIds) {
    }

    public EnterpriseKnowledgeService(EmbeddingModel embeddingModel, ObjectMapper objectMapper,
                                      @Value("${enterprise-knowledge.dir:data/enterprise-knowledge}") String dir) {
        this.vectorStore = SimpleVectorStore.builder(embeddingModel).build();
        this.objectMapper = objectMapper;
        this.dir = Path.of(dir);
    }

    @PostConstruct
    void loadFromDisk() {
        File vectorFile = dir.resolve("vector-store.json").toFile();
        if (vectorFile.exists()) {
            vectorStore.load(vectorFile);
        }
        Path registryFile = dir.resolve("registry.json");
        if (Files.exists(registryFile)) {
            try {
                Map<String, StoredDoc> loaded = objectMapper.readValue(registryFile.toFile(),
                        new TypeReference<Map<String, StoredDoc>>() {
                        });
                registry.putAll(loaded);
            } catch (IOException e) {
                throw new UncheckedIOException("加载企业知识库注册表失败: " + registryFile, e);
            }
        }
    }

    /**
     * 文档入库：切块向量化，先建新块再持久化；embedding 失败时回滚已加新块，库保持原状。
     * 重复上传同名文件/URL 视为新文档（docId 为 UUID，不去重）。
     */
    public synchronized EnterpriseDoc ingest(String title, String sourceType, String origin, String text) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("文档标题不能为空");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("文档内容为空");
        }
        String docId = UUID.randomUUID().toString();
        List<Document> pieces = splitter.split(new Document(text));
        List<Document> chunks = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            chunks.add(new Document(pieces.get(i).getText(),
                    Map.of("docId", docId, "title", title, "sourceType", sourceType, "chunkIndex", i)));
        }
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("文档切块后无有效内容");
        }
        try {
            vectorStore.add(chunks);
        } catch (Exception e) {
            // 回滚可能已部分写入的新块（Document id 预生成，delete 对不存在的 id 幂等）
            vectorStore.delete(chunks.stream().map(Document::getId).toList());
            throw e;
        }
        EnterpriseDoc doc = new EnterpriseDoc(docId, title, sourceType, origin,
                chunks.size(), Instant.now().toString());
        registry.put(docId, new StoredDoc(doc, chunks.stream().map(Document::getId).toList()));
        persist();
        return doc;
    }

    /** 文档列表，按入库时间倒序 */
    public List<EnterpriseDoc> listDocuments() {
        return registry.values().stream()
                .map(StoredDoc::doc)
                .sorted(Comparator.comparing(EnterpriseDoc::createdAt).reversed())
                .toList();
    }

    public synchronized void deleteDocument(String docId) {
        StoredDoc removed = registry.remove(docId);
        if (removed != null && !removed.chunkIds().isEmpty()) {
            vectorStore.delete(removed.chunkIds());
        }
        persist();
    }

    /**
     * 全库检索最相关的最多 5 块（带来源）。
     * 检索失败时降级返回空列表：问答侧无知识块则按约定拒答，不阻断对话。
     */
    public List<KnowledgeHit> search(String query) {
        try {
            List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query)
                    .topK(TOP_K)
                    .build());
            return hits.stream()
                    .map(doc -> new KnowledgeHit(
                            String.valueOf(doc.getMetadata().getOrDefault("docId", "")),
                            String.valueOf(doc.getMetadata().getOrDefault("title", "")),
                            String.valueOf(doc.getMetadata().getOrDefault("sourceType", "")),
                            doc.getText()))
                    .toList();
        } catch (Exception e) {
            log.warn("企业知识库检索失败，降级为空结果: {}", e.getMessage());
            return List.of();
        }
    }

    private void persist() {
        try {
            Files.createDirectories(dir);
            vectorStore.save(dir.resolve("vector-store.json").toFile());
            objectMapper.writeValue(dir.resolve("registry.json").toFile(), registry);
        } catch (IOException e) {
            throw new UncheckedIOException("企业知识库持久化失败: " + dir, e);
        }
    }
}