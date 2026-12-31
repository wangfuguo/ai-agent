package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.ReceiptVerifyResult;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReceiptVerifyServiceTest {

    private ChatClient chatClient;
    private ReceiptSampleStore sampleStore;
    private KnowledgeService knowledgeService;
    private WikiService wikiService;
    private ReceiptVerifyService service;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        sampleStore = mock(ReceiptSampleStore.class);
        knowledgeService = mock(KnowledgeService.class);
        wikiService = mock(WikiService.class);
        when(knowledgeService.retrieveRules(anyString(), anyString())).thenReturn("");
        service = new ReceiptVerifyService(chatClient, sampleStore, knowledgeService, wikiService, new ObjectMapper());
    }

    @Test
    void verifyReturnsStructuredResult() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        ReceiptVerifyResult expected = new ReceiptVerifyResult(true, 0.9, "版式与印章一致",
                List.of("抬头一致", "表格结构一致"));
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptVerifyResult.class))
                .thenReturn(expected);

        ReceiptVerifyResult result = service.verify("CUST-A", "input.jpg", new byte[]{9});

        assertThat(result).isEqualTo(expected);
    }

    @Test
    @SuppressWarnings("unchecked")
    void promptCarriesSamplesThenInputImage() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1}),
                new ReceiptSampleStore.Sample("s2.jpg", new byte[]{2})));
        ReceiptVerifyResult expected = new ReceiptVerifyResult(false, 0.2, "模板不同", List.of());
        ArgumentCaptor<Consumer<ChatClient.PromptUserSpec>> captor =
                ArgumentCaptor.forClass((Class) Consumer.class);
        when(chatClient.prompt().user(captor.capture()).call().entity(ReceiptVerifyResult.class))
                .thenReturn(expected);

        service.verify("CUST-A", "input.jpg", new byte[]{9});

        ChatClient.PromptUserSpec userSpec = mock(ChatClient.PromptUserSpec.class, RETURNS_DEEP_STUBS);
        // 链式调用：让 text()/param()/media() 返回自身，便于在同一 mock 上验证
        when(userSpec.text(anyString())).thenReturn(userSpec);
        when(userSpec.param(anyString(), any())).thenReturn(userSpec);
        when(userSpec.media(any(MimeType.class), any(Resource.class))).thenReturn(userSpec);
        captor.getValue().accept(userSpec);

        verify(userSpec).param("customerId", "CUST-A");
        verify(userSpec).param("sampleCount", 2);
        // 2 张样例 + 1 张待核验图 = 3 次 media 调用
        verify(userSpec, times(3)).media(any(MimeType.class), any(Resource.class));
    }

    @Test
    void unknownCustomerReturns404() {
        when(sampleStore.getSamples("UNKNOWN")).thenReturn(List.of());

        assertThatThrownBy(() -> service.verify("UNKNOWN", "input.jpg", new byte[]{9}))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("没有回单样例");
    }

    @Test
    void modelFailureIsWrapped() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptVerifyResult.class))
                .thenThrow(new RuntimeException("vision model timeout"));

        assertThatThrownBy(() -> service.verify("CUST-A", "input.jpg", new byte[]{9}))
                .isInstanceOf(ReceiptVerifyException.class)
                .hasMessageContaining("回单核验失败")
                .hasRootCauseMessage("vision model timeout");
    }

    @Test
    void verifyStreamEmitsDeltaThenResult() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.just("{\"customerReceipt\":true,\"confidence\":0.88,",
                        "\"reason\":\"版式一致\",\"matchedFeatures\":[\"抬头一致\"]}"));

        List<ServerSentEvent<String>> events = service.verifyStream("CUST-A", "input.jpg", new byte[]{9})
                .collectList().block();

        assertThat(events).hasSize(3);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(2).event()).isEqualTo("result");
        assertThat(events.get(2).data()).contains("\"customerReceipt\":true").contains("抬头一致");
    }

    @Test
    void verifyStreamEmitsErrorOnFailure() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.error(new RuntimeException("stream broken")));

        List<ServerSentEvent<String>> events = service.verifyStream("CUST-A", "input.jpg", new byte[]{9})
                .collectList().block();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).data()).contains("回单核验失败");
    }

    @Test
    void verifyWritesBackObservation() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        ReceiptVerifyResult expected = new ReceiptVerifyResult(true, 0.9, "版式一致", List.of("抬头一致"));
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptVerifyResult.class))
                .thenReturn(expected);

        service.verify("CUST-A", "input.jpg", new byte[]{9});

        verify(wikiService).recordObservation("CUST-A", "input.jpg", expected);
    }

    @Test
    void writeBackFailureDoesNotBreakVerify() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        ReceiptVerifyResult expected = new ReceiptVerifyResult(true, 0.9, "版式一致", List.of());
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(ReceiptVerifyResult.class))
                .thenReturn(expected);
        org.mockito.Mockito.doThrow(new RuntimeException("disk full"))
                .when(wikiService).recordObservation(anyString(), anyString(), any());

        assertThat(service.verify("CUST-A", "input.jpg", new byte[]{9})).isEqualTo(expected);
    }

    @Test
    void verifyStreamAlsoWritesBackObservation() {
        when(sampleStore.getSamples("CUST-A")).thenReturn(List.of(
                new ReceiptSampleStore.Sample("s1.png", new byte[]{1})));
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.just("{\"customerReceipt\":true,\"confidence\":0.88,",
                        "\"reason\":\"版式一致\",\"matchedFeatures\":[\"抬头一致\"]}"));

        service.verifyStream("CUST-A", "input.jpg", new byte[]{9}).collectList().block();

        verify(wikiService).recordObservation(eq("CUST-A"), eq("input.jpg"), any(ReceiptVerifyResult.class));
    }
}