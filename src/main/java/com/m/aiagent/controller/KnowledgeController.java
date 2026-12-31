package com.m.aiagent.controller;

import com.m.aiagent.model.RuleHit;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.service.KnowledgeService;
import com.m.aiagent.service.WikiService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private final KnowledgeService knowledgeService;
    private final WikiService wikiService;

    public KnowledgeController(KnowledgeService knowledgeService, WikiService wikiService) {
        this.knowledgeService = knowledgeService;
        this.wikiService = wikiService;
    }

    /** 上传某客户的规则文档（txt/md），切块向量化入库 */
    @PostMapping("/{customerId}")
    public Map<String, Object> upload(@PathVariable String customerId,
                                      @RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("上传文件为空");
        }
        String text;
        try {
            text = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件失败: " + file.getOriginalFilename(), e);
        }
        int chunks = knowledgeService.ingest(customerId, file.getOriginalFilename(), text);
        return Map.of("customerId", customerId, "chunks", chunks);
    }

    /** 列出已入库的客户及文档块数 */
    @GetMapping
    public Map<String, Integer> list() {
        return knowledgeService.listCustomers();
    }

    /** 按查询召回某客户规则（带 ruleId/页来源引用），供调试与审计 */
    @GetMapping("/{customerId}/rules")
    public List<RuleHit> rules(@PathVariable String customerId,
                               @RequestParam("query") String query) {
        return knowledgeService.retrieveRuleHits(customerId, query);
    }

    /** 查看某客户的 Wiki 规则页（编译产物，含 ruleId 与待审冲突） */
    @GetMapping("/{customerId}/wiki")
    public WikiPage wiki(@PathVariable String customerId) {
        WikiPage page = wikiService.getPage(customerId, WikiService.DEFAULT_TOPIC);
        if (page.version() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户 " + customerId + " 没有 Wiki 规则页");
        }
        return page;
    }

    /** 查看核验结论回写的观察记录（草稿编译素材） */
    @GetMapping("/{customerId}/observations")
    public List<String> observations(@PathVariable String customerId) {
        return wikiService.getObservations(customerId);
    }

    /** 待人工审核的规则草稿列表 */
    @GetMapping("/{customerId}/drafts")
    public List<WikiDraft> drafts(@PathVariable String customerId) {
        return wikiService.listDrafts(customerId);
    }

    /** 观察记录编译为草稿（不触碰正式规则页），返回新增草稿 */
    @PostMapping("/{customerId}/drafts/compile")
    public List<WikiDraft> compileDrafts(@PathVariable String customerId) {
        return wikiService.compileDrafts(customerId);
    }

    /** 审核通过：草稿合入规则页并重建向量索引，新规则即刻可被 RAG 召回 */
    @PostMapping("/{customerId}/drafts/{draftId}/approve")
    public Map<String, Object> approveDraft(@PathVariable String customerId, @PathVariable String draftId) {
        WikiPage page = wikiService.approveDraft(customerId, draftId);
        int chunks = knowledgeService.reindex(customerId);
        return Map.of("customerId", customerId, "draftId", draftId,
                "version", page.version(), "chunks", chunks);
    }

    /** 按当前 Wiki 规则页重建向量索引：审核通过后索引重建失败（如 embedding 超时）时的修复入口 */
    @PostMapping("/{customerId}/reindex")
    public Map<String, Object> reindex(@PathVariable String customerId) {
        int chunks = knowledgeService.reindex(customerId);
        return Map.of("customerId", customerId, "chunks", chunks);
    }

    /** 审核驳回：丢弃草稿，正式规则页不受影响 */
    @PostMapping("/{customerId}/drafts/{draftId}/reject")
    public Map<String, Object> rejectDraft(@PathVariable String customerId, @PathVariable String draftId) {
        wikiService.rejectDraft(customerId, draftId);
        return Map.of("customerId", customerId, "draftId", draftId, "rejected", true);
    }

    /** 删除某客户的全部规则文档 */
    @DeleteMapping("/{customerId}")
    public Map<String, Object> delete(@PathVariable String customerId) {
        knowledgeService.deleteCustomer(customerId);
        return Map.of("customerId", customerId, "deleted", true);
    }
}