package com.m.aiagent.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.FieldComparison;
import com.m.aiagent.model.MatchRequest;
import com.m.aiagent.model.MatchResult;
import com.m.aiagent.model.Waybill;
import com.m.aiagent.service.WaybillMatchException;
import com.m.aiagent.service.WaybillMatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WaybillMatchController.class)
class WaybillMatchControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private WaybillMatchService waybillMatchService;

    private final Waybill waybill = new Waybill("C001", "华为技术有限公司", "13800000000",
            "广东省深圳市龙岗区", "顺丰速运有限公司", "13900000000",
            "上海市浦东新区", "聚乙烯颗粒", 1000.0, 50, "2026-12-01");

    @Test
    void matchReturnsResult() throws Exception {
        MatchResult result = new MatchResult(true, 0.92, "各字段一致",
                List.of(new FieldComparison("shipperPhone", "13800000000", "13800000000",
                        FieldComparison.Verdict.MATCH, "电话一致")));
        when(waybillMatchService.match(any(), any())).thenReturn(result);

        mockMvc.perform(post("/api/waybill/match")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new MatchRequest(waybill, waybill))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sameWaybill").value(true))
                .andExpect(jsonPath("$.confidence").value(0.92))
                .andExpect(jsonPath("$.fieldComparisons[0].verdict").value("MATCH"));
    }

    @Test
    void missingWaybillReturns400() throws Exception {
        mockMvc.perform(post("/api/waybill/match")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyWaybill\":null,\"customerWaybill\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void matchFailureReturns502() throws Exception {
        when(waybillMatchService.match(any(), any()))
                .thenThrow(new WaybillMatchException("运单比对失败：模型超时", new RuntimeException()));

        mockMvc.perform(post("/api/waybill/match")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new MatchRequest(waybill, waybill))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("运单比对失败：模型超时"));
    }
}