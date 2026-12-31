package com.m.aiagent.controller;

import com.m.aiagent.model.ReceiptExtractResult;
import com.m.aiagent.model.ReceiptVerifyResult;
import com.m.aiagent.service.ReceiptExtractException;
import com.m.aiagent.service.ReceiptExtractService;
import com.m.aiagent.service.ReceiptSampleStore;
import com.m.aiagent.service.ReceiptVerifyException;
import com.m.aiagent.service.ReceiptVerifyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ReceiptController.class)
class ReceiptControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReceiptSampleStore sampleStore;

    @MockitoBean
    private ReceiptVerifyService verifyService;

    @MockitoBean
    private ReceiptExtractService extractService;

    @Test
    void uploadSampleReturnsCount() throws Exception {
        when(sampleStore.addSample(eq("CUST-A"), anyString(), any())).thenReturn(2);
        MockMultipartFile file = new MockMultipartFile("file", "receipt.png", "image/png", new byte[]{1});

        mockMvc.perform(multipart("/api/receipt/samples/CUST-A").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value("CUST-A"))
                .andExpect(jsonPath("$.sampleCount").value(2));
    }

    @Test
    void listSamplesReturnsCustomers() throws Exception {
        when(sampleStore.listCustomers()).thenReturn(Map.of("CUST-A", 2));

        mockMvc.perform(get("/api/receipt/samples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.CUST-A").value(2));
    }

    @Test
    void verifyReturnsResult() throws Exception {
        ReceiptVerifyResult result = new ReceiptVerifyResult(true, 0.9, "版式一致", List.of("抬头一致"));
        when(verifyService.verify(eq("CUST-A"), anyString(), any())).thenReturn(result);
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        mockMvc.perform(multipart("/api/receipt/verify").file(image).param("customerId", "CUST-A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerReceipt").value(true))
                .andExpect(jsonPath("$.confidence").value(0.9))
                .andExpect(jsonPath("$.matchedFeatures[0]").value("抬头一致"));
    }

    @Test
    void verifyUnknownCustomerReturns404() throws Exception {
        when(verifyService.verify(eq("UNKNOWN"), anyString(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "客户 UNKNOWN 没有回单样例，请先上传样例图片"));
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        mockMvc.perform(multipart("/api/receipt/verify").file(image).param("customerId", "UNKNOWN"))
                .andExpect(status().isNotFound());
    }

    @Test
    void verifyModelFailureReturns502() throws Exception {
        when(verifyService.verify(eq("CUST-A"), anyString(), any()))
                .thenThrow(new ReceiptVerifyException("回单核验失败：模型超时", new RuntimeException()));
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        mockMvc.perform(multipart("/api/receipt/verify").file(image).param("customerId", "CUST-A"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("回单核验失败：模型超时"));
    }

    @Test
    void extractReturnsResult() throws Exception {
        ReceiptExtractResult result = new ReceiptExtractResult("HD20261201001", "SF123456",
                "顺丰速运有限公司", "2026-12-01", 0.93, "右上角印刷体");
        when(extractService.extract(eq("CUST-A"), anyString(), any())).thenReturn(result);
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        mockMvc.perform(multipart("/api/receipt/extract").file(image).param("customerId", "CUST-A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiptNo").value("HD20261201001"))
                .andExpect(jsonPath("$.waybillNo").value("SF123456"))
                .andExpect(jsonPath("$.confidence").value(0.93));
    }

    @Test
    void extractModelFailureReturns502() throws Exception {
        when(extractService.extract(eq("CUST-A"), anyString(), any()))
                .thenThrow(new ReceiptExtractException("回单号识别失败：模型超时", new RuntimeException()));
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        mockMvc.perform(multipart("/api/receipt/extract").file(image).param("customerId", "CUST-A"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("回单号识别失败：模型超时"));
    }
}