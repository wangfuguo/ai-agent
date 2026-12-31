package com.m.aiagent.config;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 回单核验 ChatClient 配置：使用 qwen3-vl-plus 视觉模型（multiModel 走多模态端点），
 * 与文本运单比对的 ChatClient 相互独立。
 * 注：旧版 qwen-vl-max/qwen-vl-plus 已下线，DashScope 会返回 404 Model not exist。
 */
@Configuration
public class ReceiptVerifyChatClientConfig {

    static final String SYSTEM_PROMPT = """
            你是一名物流回单核验专家。用户会提供某个客户的回单样例图片（1~3 张）和一张待核验图片，
            你需要判断待核验图片是否为该客户的回单。

            判定规则：
            1. 版式/模板相似是主要证据：抬头样式、公司 logo、表格结构与栏目、字体、联次、印章样式与位置。
            2. 待核验图上可读的客户名称/公司名文字是强佐证，与样例一致可显著提高置信度。
            3. 手写内容、运单号、日期、货物明细等可变信息不同，不影响"同一客户回单"的判定。
            4. 待核验图与样例模板明显不同，或根本不是回单（如风景照片、其他类型单据）时，判为 false。
            5. 图片模糊无法辨认时，判为 false 并在 reason 中说明。
            6. confidence 达到 0.75 及以上时 customerReceipt 才允许为 true。
            7. 如用户消息中【客户专属规则】内容非"（无）"，以其为判定的重要优先依据。

            输出要求：
            - reason 用中文简要说明判定依据，指出关键一致点或差异点。
            - matchedFeatures 列出命中的具体特征（如"抬头一致""表格结构一致""红色圆形印章位置一致"），判否时可为空列表。
            - confidence 为 0 到 1 之间的小数。
            """;

    @Bean
    public ChatClient receiptVerifyChatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultOptions(DashScopeChatOptions.builder()
                        .model("qwen3-vl-plus")
                        .temperature(0.1)
                        .multiModel(true))
                .build();
    }
}