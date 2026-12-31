package com.m.aiagent.controller;

import com.m.aiagent.model.EnterpriseDoc;
import com.m.aiagent.model.KnowledgeHit;
import com.m.aiagent.service.EnterpriseDocumentParser;
import com.m.aiagent.service.EnterpriseKnowledgeService;
import com.m.aiagent.service.EnterpriseQaService;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

/** 企业知识库：文档/网页/条目入库管理 + 独立 RAG 问答（SSE） */
@RestController
@RequestMapping("/api/enterprise-knowledge")
public class EnterpriseKnowledgeController {

    private final EnterpriseKnowledgeService knowledgeService;
    private final EnterpriseDocumentParser documentParser;
    private final EnterpriseQaService qaService;

    public EnterpriseKnowledgeController(EnterpriseKnowledgeService knowledgeService,
                                         EnterpriseDocumentParser documentParser,
                                         EnterpriseQaService qaService) {
        this.knowledgeService = knowledgeService;
        this.documentParser = documentParser;
        this.qaService = qaService;
    }

    /** 上传文档（txt/md/pdf/doc/docx），Tika 解析后切块入库 */
    @PostMapping("/documents")
    public EnterpriseDoc upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("上传文件为空");
        }
        String fileName = file.getOriginalFilename();
        String text = documentParser.parseFile(fileName, readBytes(file));
        return knowledgeService.ingest(fileName, "file", fileName, text);
    }

    /** 抓取网页入库，title 缺省取 HTML 标题，再缺省取 URL */
    @PostMapping("/urls")
    public EnterpriseDoc ingestUrl(@RequestBody UrlRequest request) {
        EnterpriseDocumentParser.ParsedPage page = documentParser.fetchUrl(request.url());
        String title = request.title() == null || request.title().isBlank() ? page.title() : request.title().trim();
        if (title.isBlank()) {
            title = request.url();
        }
        return knowledgeService.ingest(title, "url", request.url(), page.text());
    }

    /** 在线编辑条目入库（FAQ 式，标题+正文） */
    @PostMapping("/entries")
    public EnterpriseDoc ingestEntry(@RequestBody EntryRequest request) {
        if (request.title() == null || request.title().isBlank()) {
            throw new IllegalArgumentException("条目标题不能为空");
        }
        return knowledgeService.ingest(request.title().trim(), "entry", "在线条目", request.content());
    }

    /** 文档列表（含块数、来源类型、入库时间） */
    @GetMapping("/documents")
    public List<EnterpriseDoc> list() {
        return knowledgeService.listDocuments();
    }

    /** 删除文档全部块 */
    @DeleteMapping("/documents/{docId}")
    public Map<String, Object> delete(@PathVariable String docId) {
        knowledgeService.deleteDocument(docId);
        return Map.of("docId", docId, "deleted", true);
    }

    /** 按查询全库召回（带来源），供调试与审计 */
    @GetMapping("/search")
    public List<KnowledgeHit> search(@RequestParam("query") String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        return knowledgeService.search(query);
    }

    /** 知识库问答：SSE 推送 sources/delta/result/error，conversationId 由前端生成（UUID） */
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestParam("message") String message,
                                              @RequestParam("conversationId") String conversationId) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message 不能为空");
        }
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException("conversationId 不能为空");
        }
        return qaService.chat(message, conversationId);
    }

    /** URL 入库请求 */
    public record UrlRequest(String url, String title) {
    }

    /** 在线条目入库请求 */
    public record EntryRequest(String title, String content) {
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败: " + file.getOriginalFilename(), e);
        }
    }
}