package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RouterServiceTest {

    private ChatClient chatClient;
    private ChatImageStore imageStore;
    private RouterService service;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        imageStore = new ChatImageStore();
        service = new RouterService(chatClient, mock(ReceiptVerifyService.class),
                mock(ReceiptExtractService.class), mock(WaybillMatchService.class),
                mock(KnowledgeService.class), mock(WikiService.class), imageStore, new ObjectMapper());
    }

    @Test
    void chatStreamsDeltasThenAggregatedResult() {
        when(chatClient.prompt().tools(any()).user(anyString()).stream().content())
                .thenReturn(Flux.just("核验通过，", "回单号 HD001。"));

        List<ServerSentEvent<String>> events = service.chat("核验并提取", "yto", null, null)
                .collectList().block();

        assertThat(events).hasSize(3);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(0).data()).isEqualTo("核验通过，");
        assertThat(events.get(1).event()).isEqualTo("delta");
        assertThat(events.get(2).event()).isEqualTo("result");
        assertThat(events.get(2).data()).contains("核验通过，回单号 HD001。");
    }

    @Test
    void chatUserTextCarriesCustomerAndImageContext() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        when(chatClient.prompt().tools(any()).user(captor.capture()).stream().content())
                .thenReturn(Flux.just("ok"));
        String ref = imageStore.put("input.jpg", new byte[]{9});

        service.chat("核验这张回单", "yto", ref, "input.jpg").collectList().block();

        assertThat(captor.getValue())
                .contains("客户ID=yto")
                .contains(ref)
                .contains("input.jpg")
                .contains("核验这张回单");
    }

    @Test
    void chatEmitsErrorEventOnStreamFailure() {
        when(chatClient.prompt().tools(any()).user(anyString()).stream().content())
                .thenReturn(Flux.error(new RuntimeException("model timeout")));

        List<ServerSentEvent<String>> events = service.chat("你好", "yto", null, null)
                .collectList().block();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).data()).contains("路由对话失败").contains("model timeout");
    }

    @Test
    void chatRemovesSessionImageWhenStreamEnds() {
        when(chatClient.prompt().tools(any()).user(anyString()).stream().content())
                .thenReturn(Flux.just("ok"));
        String ref = imageStore.put("input.jpg", new byte[]{9});

        service.chat("核验", "yto", ref, "input.jpg").collectList().block();

        assertThat(imageStore.get(ref)).isNull();
    }

    @Test
    void chatRemovesSessionImageOnFailureToo() {
        when(chatClient.prompt().tools(any()).user(anyString()).stream().content())
                .thenReturn(Flux.error(new RuntimeException("broken")));
        String ref = imageStore.put("input.jpg", new byte[]{9});

        service.chat("核验", "yto", ref, "input.jpg").collectList().block();

        assertThat(imageStore.get(ref)).isNull();
    }

    @Test
    void toolEventsAreMergedIntoEventStream() {
        // 捕获每请求的 AgentTools，在模型流订阅期间真实触发一次工具调用 → sink 发出 tool 事件
        ArgumentCaptor<AgentTools> toolsCaptor = ArgumentCaptor.forClass(AgentTools.class);
        when(chatClient.prompt().tools(toolsCaptor.capture()).user(anyString()).stream().content())
                .thenAnswer(inv -> Flux.defer(() -> {
                    toolsCaptor.getValue().searchCustomerRules("yto", "回单号");
                    return Flux.just("ok");
                }));

        List<ServerSentEvent<String>> events = service.chat("查规则", "yto", null, null)
                .collectList().block();

        // merge 后 tool 事件与回答流并存，且 sink 关闭后整个流正常完成（不悬挂）
        assertThat(events).hasSize(3);
        assertThat(events).extracting(ServerSentEvent::event)
                .containsExactlyInAnyOrder("tool", "delta", "result");
        assertThat(events).filteredOn(e -> "tool".equals(e.event()))
                .singleElement()
                .satisfies(e -> assertThat(e.data()).isEqualTo("searchCustomerRules(yto)"));
    }
}