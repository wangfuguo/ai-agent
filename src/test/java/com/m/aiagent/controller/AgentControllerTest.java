package com.m.aiagent.controller;

import com.m.aiagent.service.ChatImageStore;
import com.m.aiagent.service.RouterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import reactor.core.publisher.Flux;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AgentController.class)
class AgentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RouterService routerService;

    @MockitoBean
    private ChatImageStore imageStore;

    @Test
    void chatUploadsImageAndStreamsSse() throws Exception {
        when(imageStore.put(eq("input.jpg"), any())).thenReturn("ref-1");
        when(routerService.chat("核验这张回单", "yto", "ref-1", "input.jpg"))
                .thenReturn(Flux.just(
                        ServerSentEvent.<String>builder().event("tool").data("verifyReceipt(yto)").build(),
                        ServerSentEvent.<String>builder().event("delta").data("核验通过").build(),
                        ServerSentEvent.<String>builder().event("result").data("{\"answer\":\"核验通过\"}").build()));
        MockMultipartFile image = new MockMultipartFile("image", "input.jpg", "image/jpeg", new byte[]{9});

        MvcResult mvcResult = mockMvc.perform(multipart("/api/agent/chat").file(image)
                        .param("message", "核验这张回单").param("customerId", "yto"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult dispatched = mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andReturn();
        // MockHttpServletResponse 默认按 ISO-8859-1 解码，SSE 中文需显式 UTF-8 读取
        String body = dispatched.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(body)
                .contains("event:tool").contains("verifyReceipt(yto)").contains("核验通过");
        verify(imageStore).put(eq("input.jpg"), any());
    }

    @Test
    void chatWithoutImagePassesNullRef() throws Exception {
        when(routerService.chat(eq("你好"), eq("yto"), isNull(), isNull()))
                .thenReturn(Flux.just(ServerSentEvent.<String>builder().event("result").data("{}").build()));

        MvcResult mvcResult = mockMvc.perform(multipart("/api/agent/chat")
                        .param("message", "你好").param("customerId", "yto"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(mvcResult)).andExpect(status().isOk());
        verify(routerService).chat("你好", "yto", null, null);
    }

    @Test
    void chatBlankMessageReturns400() throws Exception {
        mockMvc.perform(multipart("/api/agent/chat").param("message", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("message 不能为空"));
    }
}