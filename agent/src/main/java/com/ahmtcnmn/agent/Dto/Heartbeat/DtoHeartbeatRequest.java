package com.ahmtcnmn.agent.Dto.Heartbeat;

/**
 * rulesVersion: Agent'ın çalışan kural sürümü (kural yoksa null); Manager panelde senkron durumunu gösterir.
 * inventoryHash: son toplanan envanterin SHA-256'sı (henüz toplanmadıysa null); Manager kendisindekiyle karşılaştırır.
 */
public record DtoHeartbeatRequest(String rulesVersion, String inventoryHash) {}
