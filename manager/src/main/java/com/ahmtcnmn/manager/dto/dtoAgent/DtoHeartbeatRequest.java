package com.ahmtcnmn.manager.dto.dtoAgent;

import jakarta.validation.constraints.Size;

/**
 * rulesVersion: Agent'ın çalışan kural sürümü (yoksa null). inventoryHash: Agent'taki son envanterin SHA-256'sı (yoksa null).
 * Eski Agent'lar gövde göndermez ya da inventoryHash alanı olmaz.
 */
public record DtoHeartbeatRequest(@Size(max = 64) String rulesVersion, @Size(max = 64) String inventoryHash) {}
