package com.ahmtcnmn.manager.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

import com.ahmtcnmn.manager.dto.Decision.DtoDecisionStream;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.service.DecisionService;
import com.ahmtcnmn.manager.service.DecisionStreamNotifier;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Agent: ban kararlarındaki değişiklikleri çeker (X-API-KEY, ApiKeyInterceptor korur).
 * Yeni Agent endpoint'leri /api/agent/** altında (panel endpoint'leriyle auth çakışmasın).
 *
 * wait (saniye, Madde 16.5): verilirse ve değişiklik yoksa istek yeni bir değişikliğe kadar en fazla wait sn bekletilir
 * (long-polling). Verilmezse (eski Agent'lar) hemen yanıt döner.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/agent/decisions")
public class AgentDecisionStreamController {

    private final DecisionService decisionService;
    private final DecisionStreamNotifier notifier;

    @GetMapping("/stream")
    public DeferredResult<DtoDecisionStream> stream(
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "false") boolean startup,
            @RequestParam(defaultValue = "0") int wait,
            HttpServletRequest request) {
        Agent agent = (Agent) request.getAttribute("authenticatedAgent");
        if (startup || wait <= 0) {
            DeferredResult<DtoDecisionStream> now = new DeferredResult<>();
            now.setResult(decisionService.stream(agent, after, startup));
            return now;
        }
        return notifier.await(agent, after, wait);
    }
}
