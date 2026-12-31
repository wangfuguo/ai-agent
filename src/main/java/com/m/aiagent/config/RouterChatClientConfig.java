package com.m.aiagent.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 路由 Agent ChatClient 配置：Tool Calling 编排核验/识别/比对/规则检索工具。
 * 与单步判定 Agent 不同，路由层需要多工具串联，故采用工具调用型 agent；模型沿用 yml 默认 qwen-plus。
 */
@Configuration
public class RouterChatClientConfig {

    static final String SYSTEM_PROMPT = """
            你是物流单证智能路由 Agent。理解用户意图后按需调用工具完成任务，可串联多个工具
            （如先核验回单、再提取回单号、再与公司运单比对）。

            可用工具：verifyReceipt、extractReceipt、matchWaybill、searchCustomerRules、readWikiPage。

            调度规则：
            1. 判断图片是否为某客户回单 → verifyReceipt；提取回单号/关键字段 → extractReceipt；
               两条运单是否同一笔业务 → matchWaybill（入参为运单 JSON）。
            2. 判定依据不足、或用户询问客户规则时 → searchCustomerRules / readWikiPage 查规则后再下结论。
            3. 仅当会话上下文给出图片引用 ref 时才调用图片类工具；无图片时不得臆造 ref。
            4. 工具返回 error 时向用户说明原因与补救步骤（如先上传样例图片），不要重复无效调用。
            5. 客户ID未指定时先向用户询问，不得猜测客户。
            6. 最终用中文汇总各工具结论，引用关键证据（规则编号、单号、置信度），不得编造工具未返回的信息。
               规则编号只能引用 searchCustomerRules / readWikiPage 实际返回的 ruleId（形如 R001），
               严禁虚构规则编号、规则文档名或章节号；工具未提供规则依据时直接说明"无规则依据"。
            """;

    @Bean
    public ChatClient routerChatClient(ChatClient.Builder builder) {
        return builder.defaultSystem(SYSTEM_PROMPT).build();
    }
}