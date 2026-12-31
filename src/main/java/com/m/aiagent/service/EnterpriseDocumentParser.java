package com.m.aiagent.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 企业知识文档解析：Tika 统一解析 PDF/Word/txt/md/HTML 为纯文本。
 * URL 用 JDK HttpClient 抓取后同样走 Tika（HTML 提取正文），无需额外爬虫依赖。
 */
@Component
public class EnterpriseDocumentParser {

    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of("txt", "md", "pdf", "doc", "docx");
    private static final Pattern TITLE_PATTERN =
            Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    /** 网页抓取结果：title 为 HTML 标题（可能为空），text 为正文纯文本 */
    public record ParsedPage(String title, String text) {
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** 解析上传文件为纯文本；格式不支持/内容为空抛 IllegalArgumentException，解析异常抛 502 异常 */
    public String parseFile(String fileName, byte[] bytes) {
        String extension = extensionOf(fileName);
        if (!SUPPORTED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("不支持的文档格式: " + fileName + "，仅支持 txt/md/pdf/doc/docx");
        }
        return parseWithTika(fileName, bytes);
    }

    /** 抓取网页并解析正文；URL 非法抛 IllegalArgumentException，抓取/解析失败抛 502 异常 */
    public ParsedPage fetchUrl(String url) {
        URI uri = parseHttpUri(url);
        HttpResponse<byte[]> response;
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Mozilla/5.0 (compatible; EnterpriseKnowledgeBot/1.0)")
                    .GET()
                    .build();
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new EnterpriseKnowledgeException("网页抓取失败: " + url + "，" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EnterpriseKnowledgeException("网页抓取被中断: " + url, e);
        }
        if (response.statusCode() != 200) {
            throw new EnterpriseKnowledgeException("网页抓取失败: " + url + "，HTTP " + response.statusCode());
        }
        List<Document> docs = readTika(uri.toString(), response.body());
        String text = joinText(docs);
        if (text.isBlank()) {
            throw new IllegalArgumentException("网页正文为空: " + url);
        }
        return new ParsedPage(htmlTitle(response.body()), text);
    }

    /** TikaDocumentReader 不回填标题元数据，直接从 HTML 头部提取 <title> */
    private static String htmlTitle(byte[] html) {
        String head = new String(html, 0, Math.min(html.length, 8192), StandardCharsets.UTF_8);
        Matcher matcher = TITLE_PATTERN.matcher(head);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private String parseWithTika(String fileName, byte[] bytes) {
        String text = joinText(readTika(fileName, bytes));
        if (text.isBlank()) {
            throw new IllegalArgumentException("文档解析后内容为空: " + fileName);
        }
        return text;
    }

    private static List<Document> readTika(String fileName, byte[] bytes) {
        try {
            // TikaDocumentReader 依赖 Resource.getFilename() 辅助识别类型，匿名子类补上文件名
            ByteArrayResource resource = new ByteArrayResource(bytes) {
                @Override
                public String getFilename() {
                    return fileName;
                }
            };
            return new TikaDocumentReader(resource).get();
        } catch (Exception e) {
            throw new EnterpriseKnowledgeException("文档解析失败: " + fileName + "，" + e.getMessage(), e);
        }
    }

    private static String joinText(List<Document> docs) {
        return String.join("\n", docs.stream().map(Document::getText).filter(t -> t != null && !t.isBlank()).toList());
    }

    private static URI parseHttpUri(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("非法 URL: " + url);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            throw new IllegalArgumentException("非法 URL: " + url + "，仅支持 http/https");
        }
        return uri;
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase();
    }
}