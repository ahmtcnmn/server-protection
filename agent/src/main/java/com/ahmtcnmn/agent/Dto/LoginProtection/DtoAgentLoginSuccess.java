package com.ahmtcnmn.agent.Dto.LoginProtection;

/** Korunan yolda doğru giriş (POST /api/agent/login-protection/login). Alan adları Manager'dakiyle aynı. */
public record DtoAgentLoginSuccess(String serverName, String ip) {}
