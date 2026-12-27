package com.ahmtcnmn.manager.dto.dtoAgent;

/**
 * rulesVersion: Agent'ın çalıştırması gereken kural sürümü; farklıysa GET /api/agent/rules ile çeker.
 * inventoryRequested: Manager'daki son envanter Agent'ınkinden farklı; Agent POST /api/agent/inventory ile gönderir.
 * loginProtectionVersion: bu Agent'ın giriş koruması ayarlarının sürümü (Madde 18d); Agent uyguladığından farklıysa
 * GET /api/agent/login-protection ile çeker. Alan sona eklendi: eski Agent'lar bilinmeyen alanı yok sayar.
 */
public record DtoHeartbeatResponse(String rulesVersion, boolean inventoryRequested, String loginProtectionVersion) {}
