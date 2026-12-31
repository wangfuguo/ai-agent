package com.m.aiagent.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.ChatModelSummarizer;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 企业知识库问答 ChatClient 配置：强约束的 grounded QA——只依据检索知识块回答、
 * 引用编号、无依据明确拒答。多轮记忆用 spring-ai-session（按 conversationId 隔离）：
 * 超过 10 轮触发 compaction，保留最近 6 轮原文，更早的轮次由模型滚动摘要替代，
 * 原始事件日志不删除、仍可检索。
 */
@Configuration
public class EnterpriseQaChatClientConfig {

    static final String SYSTEM_PROMPT = """
            你是企业知识库问答助手。每轮用户消息会附带从企业知识库检索的"知识库内容"，
            知识块以 [1] [2] 等编号标识，请严格遵守：

            1. 企业制度类问题只依据本轮"知识库内容"回答，可结合对话历史理解追问指代（如"那试用期呢"），
               但历史回答不能作为企业规定的事实依据。
            2. 回顾对话本身的元问题（如"我刚才问了哪些问题""总结我们的对话"）依据对话历史
               （含历史问答与摘要）如实回答，不需要知识库支撑，也不标注引用编号。
            3. 结论与关键数据处标注引用的知识块编号，如 [1]、[2][3]；只能引用本轮实际给出的编号，
               严禁虚构编号、文档名或章节。
            4. 知识库内容为空、或与问题无关、或不足以支撑结论时（回顾对话的元问题除外），明确回答
               "知识库中未找到相关内容"，并建议补充相关文档；不得用通用常识编造企业规定。
            5. 用中文回答，先给结论再给依据，条理清晰；涉及制度条款时注明出处文档标题。
            """;

    /** 摘要调用的系统提示词：滚动摘要保留关键事实，供后续轮次理解指代 */
    static final String SUMMARY_SYSTEM_PROMPT = """
            你是对话摘要助手。请把提供的对话历史压缩为简洁的第三人称摘要，
            保留关键事实、结论、用户偏好与未解决的问题；如有先前摘要，自然地合并而非照抄。
            摘要将替代原始对话进入后续上下文，请用中文书写，简洁但完整。
            """;

    @Bean
    public SessionService enterpriseQaSessionService() {
        return DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
    }

    @Bean
    public ChatClient enterpriseQaChatClient(ChatClient.Builder builder, SessionService enterpriseQaSessionService,
                                             ChatModel chatModel) {
        return builder.defaultSystem(SYSTEM_PROMPT)
                .defaultAdvisors(SessionAdvisors.builder(enterpriseQaSessionService)
                        .compaction(new TurnCountTrigger(10), WindowCompactionStrategy.builder()
                                .lastTurns(6)
                                .summarizer(ChatModelSummarizer.builder(chatModel)
                                        .systemPrompt(SUMMARY_SYSTEM_PROMPT)
                                        .shadowPrompt("请总结我们到目前为止的对话。")
                                        .build())
                                .build())
                        // 摘要在回答返回后异步执行，不增加 SSE 响应延迟
                        .asyncCompaction(true)
                        .build())
                .build();
    }
}