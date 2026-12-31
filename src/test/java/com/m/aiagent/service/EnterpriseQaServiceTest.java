package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.KnowledgeHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.ChatModelSummarizer;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EnterpriseQaServiceTest {

    private ChatClient chatClient;
    private EnterpriseKnowledgeService knowledgeService;
    private EnterpriseQaService service;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        knowledgeService = mock(EnterpriseKnowledgeService.class);
        service = new EnterpriseQaService(chatClient, knowledgeService, new ObjectMapper());
    }

    /** mock 链与 service 调用链一致：messages(知识块).user(原始问题).advisors(session).stream() */
    private void stubStream(Flux<String> content) {
        when(chatClient.prompt()
                .messages(any(Message.class))
                .user(anyString())
                .advisors(ArgumentMatchers.<Consumer<ChatClient.AdvisorSpec>>any())
                .stream().content())
                .thenReturn(content);
    }

    @Test
    void chatEmitsSourcesThenDeltasThenResult() {
        when(knowledgeService.search("年假有几天"))
                .thenReturn(List.of(new KnowledgeHit("D1", "员工手册", "file", "入职满一年享年假5天")));
        stubStream(Flux.just("年假5天", "[1]。"));

        List<ServerSentEvent<String>> events = service.chat("年假有几天", "conv-1")
                .collectList().block();

        assertThat(events).hasSize(4);
        assertThat(events.get(0).event()).isEqualTo("sources");
        assertThat(events.get(0).data()).contains("\"index\":1").contains("员工手册").contains("D1");
        assertThat(events.get(1).event()).isEqualTo("delta");
        assertThat(events.get(2).event()).isEqualTo("delta");
        assertThat(events.get(3).event()).isEqualTo("result");
        assertThat(events.get(3).data()).contains("年假5天[1]。").contains("员工手册");
    }

    @Test
    void knowledgeBlocksGoAsSeparateMessageBeforeRawQuestion() {
        when(knowledgeService.search(anyString())).thenReturn(List.of(
                new KnowledgeHit("D1", "员工手册", "file", "年假5天"),
                new KnowledgeHit("D2", "财务制度", "entry", "报销须附发票")));
        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        ArgumentCaptor<String> questionCaptor = ArgumentCaptor.forClass(String.class);
        when(chatClient.prompt()
                .messages(messageCaptor.capture())
                .user(questionCaptor.capture())
                .advisors(ArgumentMatchers.<Consumer<ChatClient.AdvisorSpec>>any())
                .stream().content())
                .thenReturn(Flux.just("ok"));

        service.chat("年假和报销", "conv-1").collectList().block();

        // 知识块是独立前置消息（advisor 只持久化末尾 user 消息，知识块因此不落库）
        assertThat(messageCaptor.getAllValues()).hasSize(1);
        assertThat(messageCaptor.getValue()).isInstanceOf(UserMessage.class);
        assertThat(messageCaptor.getValue().getText())
                .contains("[1] 《员工手册》").contains("年假5天")
                .contains("[2] 《财务制度》").contains("报销须附发票");
        // 末尾 user 消息是原始问题，进会话日志的就是它
        assertThat(questionCaptor.getValue()).isEqualTo("年假和报销");
    }

    @Test
    void emptyKnowledgeMarksNoHitForRefusal() {
        when(knowledgeService.search(anyString())).thenReturn(List.of());
        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        when(chatClient.prompt()
                .messages(messageCaptor.capture())
                .user(anyString())
                .advisors(ArgumentMatchers.<Consumer<ChatClient.AdvisorSpec>>any())
                .stream().content())
                .thenReturn(Flux.just("知识库中未找到相关内容"));

        List<ServerSentEvent<String>> events = service.chat("火星基地在哪", "conv-1")
                .collectList().block();

        assertThat(messageCaptor.getValue().getText()).contains("（无命中）");
        assertThat(events.get(0).event()).isEqualTo("sources");
        assertThat(events.get(0).data()).isEqualTo("[]");
    }

    @Test
    void sessionStoresRawQaAndFeedsHistoryNextTurn() {
        SessionService sessionService = newSessionService();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        when(chatModel.stream(promptCaptor.capture())).thenAnswer(inv -> {
            Prompt prompt = inv.getArgument(0);
            String question = lastUserText(prompt);
            return Flux.just(chatResponse("答：" + question));
        });
        EnterpriseQaService realService = new EnterpriseQaService(
                clientWith(sessionService, chatModel, null), knowledgeService, new ObjectMapper());
        when(knowledgeService.search(anyString()))
                .thenReturn(List.of(new KnowledgeHit("D1", "员工手册", "file", "年假5天")));

        realService.chat("年假有几天", "conv-1").collectList().block();

        // 会话只存原始问答，知识块不进日志
        assertThat(sessionService.getMessages("conv-1"))
                .extracting(Message::getText)
                .containsExactly("年假有几天", "答：年假有几天");

        // 第二轮 prompt 携带上一轮原始问答 + 本轮知识块 + 本轮问题，会话隔离
        realService.chat("那试用期呢", "conv-1").collectList().block();
        assertThat(promptCaptor.getAllValues().get(1).getInstructions())
                .extracting(Message::getText)
                .contains("年假有几天", "答：年假有几天", "那试用期呢");
        assertThat(promptCaptor.getAllValues().get(1).getInstructions())
                .anyMatch(m -> m.getText().contains("知识库内容"));
        assertThat(sessionService.getMessages("conv-2")).isEmpty();
    }

    @Test
    void compactionReplacesOldTurnsWithSummaryAndKeepsLog() {
        SessionService sessionService = newSessionService();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        // QA 走 stream；摘要器走 call，两者分开 stub
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(chatResponse("答")));
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(chatResponse("早前对话的摘要"));
        // 小窗口便于验证：超过 3 轮触发，保留最近 2 轮，同步压缩保证断言确定性
        ChatClient client = clientWith(sessionService, chatModel,
                SessionAdvisors.builder(sessionService)
                        .compaction(new TurnCountTrigger(3), WindowCompactionStrategy.builder()
                                .lastTurns(2)
                                .summarizer(ChatModelSummarizer.builder(chatModel)
                                        .systemPrompt("你是对话摘要助手")
                                        .build())
                                .build())
                        .build());
        EnterpriseQaService realService = new EnterpriseQaService(client, knowledgeService, new ObjectMapper());
        when(knowledgeService.search(anyString())).thenReturn(List.of());

        for (int i = 1; i <= 4; i++) {
            realService.chat("问题" + i, "conv-c").collectList().block();
        }

        // 活动视图：摘要替代前 2 轮，最近 2 轮原文保留
        List<String> active = sessionService.getActiveMessages("conv-c").stream()
                .map(Message::getText).toList();
        assertThat(active).contains("早前对话的摘要", "问题3", "问题4");
        assertThat(active).doesNotContain("问题1", "问题2");
        // 原始事件日志不删除，被压缩的轮次仍可检索
        assertThat(sessionService.getMessages("conv-c"))
                .extracting(Message::getText)
                .contains("问题1", "问题2");
    }

    @Test
    void chatEmitsErrorEventOnStreamFailure() {
        when(knowledgeService.search(anyString())).thenReturn(List.of());
        stubStream(Flux.error(new RuntimeException("model timeout")));

        List<ServerSentEvent<String>> events = service.chat("你好", "conv-1")
                .collectList().block();

        assertThat(events).hasSize(2);
        assertThat(events.get(0).event()).isEqualTo("sources");
        assertThat(events.get(1).event()).isEqualTo("error");
        assertThat(events.get(1).data()).contains("知识库问答失败").contains("model timeout");
    }

    private static SessionService newSessionService() {
        return DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
    }

    /** 真实 SessionAdvisors + mock 模型：compaction 参数为 null 时用默认（只记忆不压缩） */
    private static ChatClient clientWith(SessionService sessionService, ChatModel chatModel,
                                         List<org.springframework.ai.chat.client.advisor.api.Advisor> advisors) {
        return ChatClient.builder(chatModel)
                .defaultSystem("你是企业知识库问答助手。")
                .defaultAdvisors(advisors != null ? advisors : SessionAdvisors.builder(sessionService).build())
                .build();
    }

    private static ChatResponse chatResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static String lastUserText(Prompt prompt) {
        List<Message> messages = prompt.getInstructions();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage) {
                return messages.get(i).getText();
            }
        }
        throw new IllegalStateException("prompt 无 user 消息");
    }
}