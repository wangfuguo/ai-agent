package com.m.aiagent.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnterpriseDocumentParserTest {

    private final EnterpriseDocumentParser parser = new EnterpriseDocumentParser();

    @Test
    void parsesTxtAndMarkdown() {
        byte[] bytes = "员工年假规定：入职满一年享年假5天".getBytes(StandardCharsets.UTF_8);

        assertThat(parser.parseFile("handbook.txt", bytes)).contains("年假5天");
        assertThat(parser.parseFile("handbook.md", "# 年假\n入职满一年享年假5天".getBytes(StandardCharsets.UTF_8)))
                .contains("年假5天");
    }

    @Test
    void rejectsUnsupportedExtension() {
        assertThatThrownBy(() -> parser.parseFile("virus.exe", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持的文档格式");
    }

    @Test
    void rejectsBlankContent() {
        assertThatThrownBy(() -> parser.parseFile("empty.txt", "   ".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内容为空");
    }

    @Test
    void rejectsInvalidUrl() {
        assertThatThrownBy(() -> parser.fetchUrl("ftp://example.com/a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("仅支持 http/https");
        assertThatThrownBy(() -> parser.fetchUrl("not a url"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("非法 URL");
        assertThatThrownBy(() -> parser.fetchUrl(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}