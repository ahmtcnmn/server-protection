package com.ahmtcnmn.engine.scenario;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Replay modunda ban kararlarını taklit eder (Madde 9). Manager'daki DecisionService.raiseScenario kurallarının
 * DB'siz aynası: IP'nin süresi dolmamış banı varsa yeni karar yok (süre de uzamaz), allowlist'teyse karar yok,
 * değilse {@code banDuration} süreli yeni ban. Elle verilen banlar ve panel işlemleri Replay'in dışında.
 * Simüle banlar (simulate modu, Madde 8) ayrı tutulur: kendi aralarında tekrar açılmaz ama isteği engellemez ve
 * gerçek banı engellemez.
 * DecisionService bu kuralları değiştirirse burası da değişmeli: ScenarioTest bu davranışları sabitler.
 */
public final class BanSimulator {

    /** Ban kararı; blockedAfter = ban süresince aynı IP'den gelen ve canlıda ufw'ye takılacak istek sayısı. */
    public static final class Ban {
        private final String ip;
        private final String rule;
        private final Instant at;
        private final Instant until;
        private final long events;
        private final boolean simulated;
        private long blockedAfter;

        Ban(String ip, String rule, Instant at, Instant until, long events, boolean simulated) {
            this.ip = ip;
            this.rule = rule;
            this.at = at;
            this.until = until;
            this.events = events;
            this.simulated = simulated;
        }

        public String ip() { return ip; }
        public String rule() { return rule; }
        public Instant at() { return at; }
        public Instant until() { return until; }
        public long events() { return events; }
        public long blockedAfter() { return blockedAfter; }
        public boolean simulated() { return simulated; }
    }

    private final Duration banDuration;
    private final Predicate<String> allowlisted;
    private final Map<String, Ban> active = new HashMap<>();
    private final Map<String, Ban> activeSimulated = new HashMap<>();
    private final List<Ban> bans = new ArrayList<>();
    private long allowlistedHits;

    public BanSimulator(Duration banDuration, Predicate<String> allowlisted) {
        if (banDuration == null || banDuration.isNegative() || banDuration.isZero()) {
            throw new IllegalArgumentException("Ban süresi pozitif olmalı");
        }
        this.banDuration = banDuration;
        this.allowlisted = allowlisted;
    }

    /** Eşik tetiklendi: Manager'ın vereceği karar. at: tetikleyen olayın zamanı. */
    public Optional<Ban> onHit(ThresholdCounter.Hit hit, Instant at) {
        Map<String, Ban> pool = hit.simulated() ? activeSimulated : active;
        if (activeBan(pool, hit.ip(), at).isPresent()) {
            return Optional.empty();
        }
        if (allowlisted.test(hit.ip())) {
            allowlistedHits++;
            return Optional.empty();
        }
        Ban ban = new Ban(hit.ip(), hit.rule(), at, at.plus(banDuration), hit.count(), hit.simulated());
        pool.put(hit.ip(), ban);
        bans.add(ban);
        return Optional.of(ban);
    }

    /** IP bu anda (gerçek) banlı mı? Banlıysa istek canlıda ufw'ye takılırdı: sayılır ve true döner. */
    public boolean blocks(String ip, Instant at) {
        Optional<Ban> ban = activeBan(active, ip, at);
        ban.ifPresent(b -> b.blockedAfter++);
        return ban.isPresent();
    }

    private static Optional<Ban> activeBan(Map<String, Ban> pool, String ip, Instant at) {
        if (ip == null) return Optional.empty();
        Ban b = pool.get(ip);
        if (b == null) return Optional.empty();
        if (b.until().isAfter(at)) return Optional.of(b);
        pool.remove(ip);
        return Optional.empty();
    }

    /** Verilen tüm banlar, zaman sırasıyla. */
    public List<Ban> bans() {
        return List.copyOf(bans);
    }

    /** Eşik tetiklendiği halde allowlist yüzünden ban verilmeyen durum sayısı. */
    public long allowlistedHits() {
        return allowlistedHits;
    }
}
