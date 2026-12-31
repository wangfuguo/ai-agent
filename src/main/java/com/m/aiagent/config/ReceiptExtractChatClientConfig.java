package com.m.aiagent.config;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.invoke.VarHandle;

/**
 * 回单号识别 ChatClient 配置：使用 qwen3-vl-plus 视觉模型（multiModel 走多模态端点），
 * 借助客户样例定位回单号标签与位置，与核验 agent 的 ChatClient 相互独立。
 */
@Configuration
public class ReceiptExtractChatClientConfig {

    static final String SYSTEM_PROMPT = """
            你是一名物流回单信息提取专家。用户会提供某个客户的回单样例图片（1~3 张）和一张待识别图片，
            你需要从待识别图片中提取回单号与关键字段。

            提取规则：
            1. 先观察样例，确定该客户回单上回单号的标签名称与位置（如右上角"回单号"标签旁、条形码下方），
               再在待识别图片的对应位置定位号码。
            2. 严格区分回单号与运单号：回单号是回单自身的编号，运单号是运输单据编号，两者不得混淆；
               样例中出现的标签措辞是重要判断依据。
            3. 手写字符谨慎辨认易混字形（0/O、1/7、8/3、5/S），结合该客户号码的常见格式判断；
               印刷字符按原样保留，不改写大小写与分隔符。
            4. 读不清或不存在的字段置为 null，禁止猜测。
            5. customerName 取回单上印刷的客户公司名称；shipDate 归一化为 yyyy-MM-dd。
            6. confidence 表示回单号识别的可信度；receiptNo 为 null 时 confidence 必须低于 0.5。
            7. 如用户消息中【客户专属规则】内容非"（无）"，以其为号码格式与定位的优先依据。

            输出要求：
            - reason 用中文简要说明回单号所在位置、印刷还是手写、识别依据。
            - confidence 为 0 到 1 之间的小数。
            """;

    @Bean
    public ChatClient receiptExtractChatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultOptions(DashScopeChatOptions.builder()
                        .model("qwen3-vl-plus")
                        .temperature(0.1)
                        .multiModel(true))
                .build();
    }
}