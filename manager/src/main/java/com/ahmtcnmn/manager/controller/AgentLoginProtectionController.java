package com.ahmtcnmn.manager.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginStatus;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginSuccess;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.service.LoginProtection.LoginProtectionService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Agent: giriş koruması ayarını çeker, uygulama sonucunu ve doğru girişleri bildirir (X-API-KEY; Madde 18d).
 * /api/agent/** yolu SecurityConfig ve WebConfig.AGENT_PATHS'te zaten tanımlı.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/agent/login-protection")
public class AgentLoginProtectionController {

    private final LoginProtectionService service;

    @GetMapping
    public DtoAgentLoginConfig config(HttpServletRequest request) {
        return service.agentConfig(agent(request).getId());
    }

    @PostMapping("/status")
    public ResponseEntity<Void> status(@Valid @RequestBody DtoAgentLoginStatus body, HttpServletRequest request) {
        service.recordStatus(agent(request), body);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login")
    public ResponseEntity<Void> login(@Valid @RequestBody DtoAgentLoginSuccess body, HttpServletRequest request) {
        return service.loginSucceeded(agent(request), body) ? ResponseEntity.noContent().build() : ResponseEntity.unprocessableEntity().build();
    }

    private static Agent agent(HttpServletRequest request) {
        return (Agent) request.getAttribute("authenticatedAgent");
    }
}
