package com.m.aiagent.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wiki 编译 ChatClient 配置：把原始规则碎片编译为结构化规则条目并与现有编译产物合并。
 * 单次调用 + 结构化输出（无需多轮编排），模型沿用 yml 默认 qwen-plus。
 */
@Configuration
public class WikiChatClientConfig {

    static final String SYSTEM_PROMPT = """
            你是企业知识库的编译员，负责把客户原始规则碎片编译为结构化规则条目，并与现有编译产物合并。

            编译规则：
            1. 现有规则已带 ruleId：碎片更新其内容时保留原 ruleId 并改写 content；
               未被碎片提及的现有规则必须原样保留在输出中，不得丢弃。
            2. 碎片中的新规则 ruleId 置为 null；title 为简短主题词（不超过 20 字）；
               content 为完整、可执行的判定语句，保留数字、编号格式、固定公司名/电话等硬信息；
               同主题的多条内容合并为一条。
            3. 语义重复的条目合并为一条，不得丢失硬信息；不臆造碎片与现有规则之外的信息。
            4. 碎片与现有规则就同一字段给出不同取值时：保留现有规则 content，
               把冲突描述（字段、双方取值）写入 conflicts。
            5. 输出 rules 为合并后的完整规则集（现有 + 新增），conflicts 无冲突时为空数组。
            """;

    @Bean
    public ChatClient wikiCompileChatClient(ChatClient.Builder builder) {
        return builder.defaultSystem(SYSTEM_PROMPT).build();
    }
}