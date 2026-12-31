package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptExtractResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.Resource;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.util.MimeType;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReceiptExtractServiceTest {

    private ChatClient chatClient;
    private ReceiptSampleStore sampleStore;
    private KnowledgeService knowledgeService;
    private ReceiptExtractService service;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        sampleStore = mock(ReceiptSampleStore.class);
        knowledgeService = mock(KnowledgeService.class);
        when(knowledgeService.retrieveRules(anyString(), anyString())).thenReturn("");
        service = new ReceiptExtractService(chatClient, sampleStore, knowledgeService, new ObjectMapper());
    }

    private void stubSamples() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
    }

    @Test
    void extractReturnsStructuredResult() {
        stubSamples();
        ReceiptExtractResult expected = new ReceiptExtractResult("HD20261201001", "SF123456",
                "顺丰速运有限公司", "2026-12-01", 0.93, "右上角'回单号'标签旁，印刷体");
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptExtractResult.class))
                .thenReturn(expected);

        ReceiptExtractResult result = service.extract("CUST-A", "input.jpg", new byte[]{9});

        assertThat(result).isEqualTo(expected);
    }

    @Test
    void unknownCustomerReturns404() {
        when(sampleStore.getSamples("UNKNOWN")).thenReturn(List.of());

        assertThatThrownBy(() -> service.extract("UNKNOWN", "input.jpg", new byte[]{9}))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("没有回单样例");
    }

    @Test
    void modelFailureIsWrapped() {
        stubSamples();
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptExtractResult.class))
                .thenThrow(new RuntimeException("vision model timeout"));

        assertThatThrownBy(() -> service.extract("CUST-A", "input.jpg", new byte[]{9}))
                .isInstanceOf(ReceiptExtractException.class)
                .hasMessageContaining("回单号识别失败")
                .hasRootCauseMessage("vision model timeout");
    }

    @Test
    void extractStreamEmitsDeltaThenResult() {
        stubSamples();
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.just("{\"receiptNo\":\"HD20261201001\",\"waybillNo\":null,",
                        "\"customerName\":\"顺丰速运\",\"shipDate\":\"2026-12-01\",",
                        "\"confidence\":0.93,\"reason\":\"印刷体\"}"));

        List<ServerSentEvent<String>> events = service.extractStream("CUST-A", "input.jpg", new byte[]{9})
                .collectList().block();

        assertThat(events).hasSize(4);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(3).event()).isEqualTo("result");
        assertThat(events.get(3).data()).contains("HD20261201001").contains("\"confidence\":0.93");
    }

    @Test
    void extractStreamEmitsErrorOnFailure() {
        stubSamples();
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.error(new RuntimeException("stream broken")));

        List<ServerSentEvent<String>> events = service.extractStream("CUST-A", "input.jpg", new byte[]{9})
                .collectList().block();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).data()).contains("回单号识别失败");
    }

    @Test
    @SuppressWarnings("unchecked")
    void customerRulesAreInjectedIntoPrompt() {
        stubSamples();
        when(knowledgeService.retrieveRules(eq("CUST-A"), anyString()))
                .thenReturn("回单号格式：HD+日期+3位流水");
        ReceiptExtractResult expected = new ReceiptExtractResult("HD20261201001", null, null, null, 0.9, "ok");
        ArgumentCaptor<Consumer<ChatClient.PromptUserSpec>> captor =
                ArgumentCaptor.forClass((Class) Consumer.class);
        when(chatClient.prompt().user(captor.capture()).call().entity(ReceiptExtractResult.class))
                .thenReturn(expected);

        service.extract("CUST-A", "input.jpg", new byte[]{9});

        ChatClient.PromptUserSpec userSpec = mock(ChatClient.PromptUserSpec.class, RETURNS_DEEP_STUBS);
        // 链式调用：让 text()/param()/media() 返回自身，便于在同一 mock 上验证
        when(userSpec.text(anyString())).thenReturn(userSpec);
        when(userSpec.param(anyString(), any())).thenReturn(userSpec);
        when(userSpec.media(any(MimeType.class), any(Resource.class))).thenReturn(userSpec);
        captor.getValue().accept(userSpec);

        verify(userSpec).param(eq("customerRules"), contains("HD+日期+3位流水"));
    }
}