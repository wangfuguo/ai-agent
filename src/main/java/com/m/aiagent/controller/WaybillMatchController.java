package com.m.aiagent.controller;

import com.m.aiagent.model.MatchRequest;
import com.m.aiagent.model.MatchResult;
import com.m.aiagent.service.WaybillMatchService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/waybill")
public class WaybillMatchController {

    private final WaybillMatchService waybillMatchService;

    public WaybillMatchController(WaybillMatchService waybillMatchService) {
        this.waybillMatchService = waybillMatchService;
    }

    @PostMapping("/match")
    public MatchResult match(@Valid @RequestBody MatchRequest request) {
        return waybillMatchService.match(request.companyWaybill(), request.customerWaybill());
    }

    /** 流式比对：SSE 推送 delta/result/error 事件 */
    @PostMapping(value = "/match/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> matchStream(@Valid @RequestBody MatchRequest request) {
        return waybillMatchService.matchStream(request.companyWaybill(), request.customerWaybill());
    }
}