package com.m.aiagent.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wiki 规则页落盘：data/wiki/{customerId}/{topic}.md。
 * Markdown 为唯一事实源：frontmatter 记页元数据，## [Rxxx] 小节记规则条目，
 * 条目内 HTML 注释记 status/source，文末「待审冲突」小节记编译冲突。
 * 另存观察记录 observations.md（核验结论回写，追加式）与草稿 drafts.json（待人工审核，非事实源）。
 */
@Component
public class WikiStore {

    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern RULE_HEADING = Pattern.compile("^## \\[(R\\d+)] (.*)$");
    private static final Pattern RULE_META = Pattern.compile("^<!-- status=(\\S+) source=(.*) -->$");
    private static final String CONFLICTS_HEADING = "## 待审冲突";
    private static final int MAX_OBSERVATIONS = 50;

    private final Path dir;
    private final ObjectMapper objectMapper;

    public WikiStore(@Value("${wiki.dir:data/wiki}") String dir, ObjectMapper objectMapper) {
        this.dir = Path.of(dir);
        this.objectMapper = objectMapper;
    }

    /** 页不存在时返回 version=0 的空页 */
    public WikiPage load(String customerId, String topic) {
        Path file = pagePath(customerId, topic);
        if (!Files.exists(file)) {
            return WikiPage.empty(customerId, topic);
        }
        try {
            return parse(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException("读取 Wiki 页失败: " + file, e);
        }
    }

    public synchronized void save(WikiPage page) {
        Path file = pagePath(page.customerId(), page.topic());
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, render(page));
        } catch (IOException e) {
            throw new UncheckedIOException("写入 Wiki 页失败: " + file, e);
        }
    }

    public synchronized void delete(String customerId, String topic) {
        try {
            Files.deleteIfExists(pagePath(customerId, topic));
        } catch (IOException e) {
            throw new UncheckedIOException("删除 Wiki 页失败: " + customerId + "/" + topic, e);
        }
    }

    public Path pagePath(String customerId, String topic) {
        validateId(customerId, "客户ID");
        validateId(topic, "页主题");
        return dir.resolve(customerId).resolve(topic + ".md");
    }

    /** 追加一条观察记录（单行），超出上限保留最近 MAX_OBSERVATIONS 条 */
    public synchronized void appendObservation(String customerId, String line) {
        List<String> lines = new ArrayList<>(loadObservations(customerId));
        lines.add(line);
        if (lines.size() > MAX_OBSERVATIONS) {
            lines = lines.subList(lines.size() - MAX_OBSERVATIONS, lines.size());
        }
        Path file = customerFile(customerId, "observations.md");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, String.join("\n", lines) + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("写入观察记录失败: " + file, e);
        }
    }

    public List<String> loadObservations(String customerId) {
        Path file = customerFile(customerId, "observations.md");
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            return Files.readAllLines(file).stream().filter(line -> !line.isBlank()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("读取观察记录失败: " + file, e);
        }
    }

    public synchronized void clearObservations(String customerId) {
        try {
            Files.deleteIfExists(customerFile(customerId, "observations.md"));
        } catch (IOException e) {
            throw new UncheckedIOException("清空观察记录失败: " + customerId, e);
        }
    }

    public List<WikiDraft> loadDrafts(String customerId) {
        Path file = customerFile(customerId, "drafts.json");
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(file.toFile(), new TypeReference<List<WikiDraft>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("读取草稿失败: " + file, e);
        }
    }

    public synchronized void saveDrafts(String customerId, List<WikiDraft> drafts) {
        Path file = customerFile(customerId, "drafts.json");
        try {
            if (drafts.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            Files.createDirectories(file.getParent());
            objectMapper.writeValue(file.toFile(), drafts);
        } catch (IOException e) {
            throw new UncheckedIOException("写入草稿失败: " + file, e);
        }
    }

    private Path customerFile(String customerId, String fileName) {
        validateId(customerId, "客户ID");
        return dir.resolve(customerId).resolve(fileName);
    }

    static String render(WikiPage page) {
        StringBuilder sb = new StringBuilder();
        sb.append("---\n")
                .append("customerId: ").append(page.customerId()).append('\n')
                .append("topic: ").append(page.topic()).append('\n')
                .append("version: ").append(page.version()).append('\n')
                .append("status: ").append(page.status()).append('\n')
                .append("updatedAt: ").append(page.updatedAt()).append('\n')
                .append("sources: ").append(String.join(", ", page.sources())).append('\n')
                .append("---\n")
                .append("# ").append(page.customerId()).append(" / ").append(page.topic()).append('\n');
        for (WikiRule rule : page.rules()) {
            sb.append("\n## [").append(rule.ruleId()).append("] ").append(rule.title()).append('\n')
                    .append("<!-- status=").append(rule.status()).append(" source=").append(rule.source()).append(" -->\n")
                    .append(rule.content()).append('\n');
        }
        if (!page.conflicts().isEmpty()) {
            sb.append('\n').append(CONFLICTS_HEADING).append('\n');
            for (String conflict : page.conflicts()) {
                sb.append("- ").append(conflict).append('\n');
            }
        }
        return sb.toString();
    }

    static WikiPage parse(String markdown) {
        String[] lines = markdown.split("\n", -1);
        Map<String, String> front = new LinkedHashMap<>();
        int i = 0;
        if (lines.length > 0 && lines[0].trim().equals("---")) {
            i = 1;
            while (i < lines.length && !lines[i].trim().equals("---")) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    front.put(lines[i].substring(0, colon).trim(), lines[i].substring(colon + 1).trim());
                }
                i++;
            }
            i++;
        }
        List<WikiRule> rules = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        String ruleId = null;
        String title = null;
        String status = "verified";
        String source = "";
        StringBuilder content = new StringBuilder();
        boolean inConflicts = false;
        for (; i < lines.length; i++) {
            String line = lines[i];
            Matcher heading = RULE_HEADING.matcher(line);
            if (heading.matches()) {
                if (ruleId != null) {
                    rules.add(new WikiRule(ruleId, title, content.toString().stripTrailing(), status, source));
                }
                ruleId = heading.group(1);
                title = heading.group(2);
                status = "verified";
                source = "";
                content.setLength(0);
                inConflicts = false;
                continue;
            }
            if (line.equals(CONFLICTS_HEADING)) {
                if (ruleId != null) {
                    rules.add(new WikiRule(ruleId, title, content.toString().stripTrailing(), status, source));
                    ruleId = null;
                }
                inConflicts = true;
                continue;
            }
            if (inConflicts) {
                if (line.startsWith("- ")) {
                    conflicts.add(line.substring(2));
                }
                continue;
            }
            if (ruleId == null) {
                continue;
            }
            Matcher meta = RULE_META.matcher(line);
            if (meta.matches()) {
                status = meta.group(1);
                source = meta.group(2);
                continue;
            }
            content.append(line).append('\n');
        }
        if (ruleId != null) {
            rules.add(new WikiRule(ruleId, title, content.toString().stripTrailing(), status, source));
        }
        String customerId = front.getOrDefault("customerId", "");
        String topic = front.getOrDefault("topic", "");
        int version = Integer.parseInt(front.getOrDefault("version", "0"));
        String sourcesText = front.getOrDefault("sources", "");
        List<String> sources = sourcesText.isEmpty() ? List.of() : List.of(sourcesText.split(", "));
        return new WikiPage(customerId, topic, version, front.getOrDefault("status", "verified"),
                front.getOrDefault("updatedAt", ""), sources, rules, conflicts);
    }

    private static void validateId(String id, String label) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("非法" + label + ": " + id + "，仅允许字母/数字/下划线/中划线，长度1~64");
        }
    }
}