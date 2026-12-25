package com.ahmtcnmn.manager.dto.Simulation;

import java.time.Instant;
import java.util.List;

/**
 * Simülasyon sekmesi (Madde 8): son {@code days} günde simulate modundaki kuralların (ya da global gözlem modunda
 * tüm kuralların) "gerçek olsaydı" vereceği kararlar.
 */
public record DtoSimulationSummary(
    boolean globalSimulation,
    int days,
    List<Rule> rules
) {
    /**
     * mode: kuralın şu anki modu (block/monitor/simulate; kural setinde yoksa null). alerts: eşik aşımı;
     * bans: simüle karar; allowlisted: allowlist yüzünden karar verilmeyen; ips: farklı IP.
     */
    public record Rule(String rule, String mode, long alerts, long bans, long allowlisted, long ips, Instant lastAt) {}
}
