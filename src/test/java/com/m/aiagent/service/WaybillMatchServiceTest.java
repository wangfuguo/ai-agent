package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.FieldComparison;
import com.m.aiagent.model.MatchResult;
import com.m.aiagent.model.Waybill;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WaybillMatchServiceTest {

    private ChatClient chatClient;
    private WaybillMatchService service;

    private final Waybill company = new Waybill("C001", "华为技术有限公司", "13800000000",
            "广东省深圳市龙岗区坂田街道", "顺丰速运有限公司", "13900000000",
            "上海市浦东新区张江高科技园区", "聚乙烯颗粒", 1000.0, 50, "2026-12-01");

    private final Waybill customer = new Waybill("K999", "华为技术", "+86 138-0000-0000",
            "深圳龙岗坂田", "顺丰速运", "13900000000",
            "上海浦东张江高科园区", "PE粒子", 1005.0, 50, "2026-12-01");

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        service = new WaybillMatchService(chatClient, new ObjectMapper());
    }

    @Test
    void matchReturnsStructuredResult() {
        MatchResult expected = new MatchResult(true, 0.92, "硬字段全部一致，名称与地址语义归一化后一致",
                List.of(new FieldComparison("consigneeAddress", "上海市浦东新区张江高科技园区",
                        "上海浦东张江高科园区", FieldComparison.Verdict.SEMANTIC_MATCH, "行政区划写法差异")));
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(MatchResult.class))
                .thenReturn(expected);

        MatchResult result = service.match(company, customer);

        assertThat(result).isEqualTo(expected);
    }

    @Test
    @SuppressWarnings("unchecked")
    void userPromptContainsBothWaybillJson() {
        MatchResult expected = new MatchResult(false, 0.1, "电话冲突", List.of());
        ArgumentCaptor<Consumer<ChatClient.PromptUserSpec>> captor =
                ArgumentCaptor.forClass((Class) Consumer.class);
        when(chatClient.prompt().user(captor.capture()).call().entity(MatchResult.class))
                .thenReturn(expected);

        service.match(company, customer);

        ChatClient.PromptUserSpec userSpec = mock(ChatClient.PromptUserSpec.class, RETURNS_DEEP_STUBS);
        // 链式调用 text().param().param()：让 text()/param() 返回自身，便于在同一 mock 上验证
        when(userSpec.text(anyString())).thenReturn(userSpec);
        when(userSpec.param(anyString(), any())).thenReturn(userSpec);
        captor.getValue().accept(userSpec);
        // 模板参数被填充：验证 text() 收到的模板包含占位符，param() 收到两条运单的 JSON
        org.mockito.Mockito.verify(userSpec).text(org.mockito.ArgumentMatchers.contains("{companyWaybill}"));
        org.mockito.Mockito.verify(userSpec).param(org.mockito.ArgumentMatchers.eq("companyWaybill"),
                org.mockito.ArgumentMatchers.contains("C001"));
        org.mockito.Mockito.verify(userSpec).param(org.mockito.ArgumentMatchers.eq("customerWaybill"),
                org.mockito.ArgumentMatchers.contains("K999"));
    }

    @Test
    void modelFailureIsWrapped() {
        when(chatClient.prompt().user(any(Consumer.class)).call().entity(MatchResult.class))
                .thenThrow(new RuntimeException("connection timeout"));

        assertThatThrownBy(() -> service.match(company, customer))
                .isInstanceOf(WaybillMatchException.class)
                .hasMessageContaining("运单比对失败")
                .hasRootCauseMessage("connection timeout");
    }

    @Test
    void matchStreamEmitsDeltaThenResult() {
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.just("{\"sameWaybill\":true,\"confidence\":0.9,",
                        "\"reason\":\"一致\",\"fieldComparisons\":[]}"));

        List<ServerSentEvent<String>> events = service.matchStream(company, customer)
                .collectList().block();

        assertThat(events).hasSize(3);
        assertThat(events.get(0).event()).isEqualTo("delta");
        assertThat(events.get(1).event()).isEqualTo("delta");
        assertThat(events.get(2).event()).isEqualTo("result");
        assertThat(events.get(2).data()).contains("\"sameWaybill\":true").contains("\"confidence\":0.9");
    }

    @Test
    void matchStreamEmitsErrorOnFailure() {
        when(chatClient.prompt().user(any(Consumer.class)).stream().content())
                .thenReturn(Flux.error(new RuntimeException("stream broken")));

        List<ServerSentEvent<String>> events = service.matchStream(company, customer)
                .collectList().block();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("error");
        assertThat(events.get(0).data()).contains("运单比对失败").contains("stream broken");
    }
}