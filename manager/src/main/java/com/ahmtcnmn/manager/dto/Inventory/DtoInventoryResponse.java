package com.ahmtcnmn.manager.dto.Inventory;

import java.time.Instant;
import java.util.List;

/**
 * Panel: bir Agent'ın son envanteri ve bir önceki snapshot'a göre değişiklikler.
 * snapshotId null → Agent henüz envanter göndermedi.
 */
public record DtoInventoryResponse(
        Long agentId,
        String hostname,
        Long snapshotId,
        String hash,
        String os,
        Instant receivedAt,
        Instant matchedAt,
        int snapshotCount,
        List<Item> items,
        Changes changes) {

    public record Item(String ecosystem, String name, String sourceName, String version, String path, boolean exposed) {}

    /** Önceki snapshot'tan bu yana: eklenen, kaldırılan ve sürümü değişen yazılımlar (previousAt null → ilk envanter). */
    public record Changes(Instant previousAt, List<Item> added, List<Item> removed, List<Changed> changed) {}

    public record Changed(String ecosystem, String name, String path, String fromVersion, String toVersion) {}
}
