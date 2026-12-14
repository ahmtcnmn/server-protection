package com.ahmtcnmn.manager.dto.dtoAgent;

/**
 * rulesVersion: Agent'ın çalıştırması gereken kural sürümü; farklıysa GET /api/agent/rules ile çeker.
 * inventoryRequested: Manager'daki son envanter Agent'ınkinden farklı; Agent POST /api/agent/inventory ile gönderir.
 */
public record DtoHeartbeatResponse(String rulesVersion, boolean inventoryRequested) {}
