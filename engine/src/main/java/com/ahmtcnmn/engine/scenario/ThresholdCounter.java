package com.ahmtcnmn.engine.scenario;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.ahmtcnmn.engine.spec.ActionSpec;

/**
 * Kural eşiği sayacı (Madde 9, Madde 5'in temeli): aynı IP'den aynı kurala ait olayları kuralın
 * {@code action.window} penceresinde sayar; sayı {@code action.threshold}'a ulaşınca {@link Hit} döner.
 *
 * Manager canlıda (EventService) ve Agent'ın Replay modu aynı sınıfı kullanır: canlı ile Replay aynı kararı verir.
 * Pencere iki ucu dahil [zaman − window, zaman]; eşik 1 ise sayılmadan tetiklenir. block ve simulate kurallar sayılır
 * (simulate'in Hit'i simulated=true taşır, karar simüle verilir; Madde 8). monitor kurallar, tanınmayan
 * kurallar (action yok) ve IP'siz olaylar sayılmaz (IP_BLOCKED olayının kuralı yoktur, eşiğe girmez).
 *
 * Saf Java: zamanı çağıran verir, engine Instant.now() çağırmaz. Bellek sınırlı: en fazla {@code maxKeys} (kural, IP)
 * anahtarı tutulur, en uzun süre kullanılmayan atılır; log'a binlerce sahte IP yazan saldırgan belleği dolduramaz.
 * Süreç yeniden başlarsa sayımlar sıfırlanır (V1'de kabul: en fazla bir pencere kadar sayım kaybolur;
 * alert ve kararlar Manager'da DB'de kalır). Thread-safe.
 */
public final class ThresholdCounter {

    /**
     * Eşiğe ulaşıldı: windowStart = pencere başı, firstAt = penceredeki ilk olay, count = penceredeki olay sayısı;
     * simulated = kural simulate modunda (karar simüle verilmeli).
     */
    public record Hit(String rule, String ip, long count, Instant windowStart, Instant firstAt, boolean simulated) {}

    public static final int DEFAULT_MAX_KEYS = 50_000;
    // Pencere başına tutulan en fazla zaman damgası: eşik en fazla 1000, fazlası yalnız alert'teki sayıyı etkiler
    private static final int MAX_STAMPS_PER_KEY = 10_000;
    // Bu kadar kayıtta bir, en uzun pencereden (24 saat) eski anahtarlar temizlenir
    private static final int PURGE_EVERY = 1_000;
    private static final Duration MAX_WINDOW = Duration.ofHours(24);

    private final int maxKeys;
    private final LinkedHashMap<String, ArrayDeque<Instant>> windows;
    private long recorded;

    public ThresholdCounter() {
        this(DEFAULT_MAX_KEYS);
    }

    public ThresholdCounter(int maxKeys) {
        if (maxKeys < 1) throw new IllegalArgumentException("maxKeys >= 1 olmalı");
        this.maxKeys = maxKeys;
        // erişim sıralı: en uzun süre kullanılmayan anahtar en başta
        this.windows = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, ArrayDeque<Instant>> eldest) {
                return size() > ThresholdCounter.this.maxKeys;
            }
        };
    }

    /** Olayı sayar; eşiğe ulaşıldıysa Hit döner. at: olayın zamanı (Manager'da geliş anı, Replay'de log satırının zamanı). */
    public synchronized Optional<Hit> record(String rule, String ip, ActionSpec action, Instant at) {
        if (rule == null || ip == null || ip.isBlank() || "unknown".equals(ip) || at == null) {
            return Optional.empty();
        }
        if (action == null || action.mode() == ActionSpec.Mode.MONITOR) {
            return Optional.empty();
        }
        boolean simulated = action.mode() == ActionSpec.Mode.SIMULATE;
        Instant since = at.minus(action.window());
        if (action.threshold() == 1) {
            return Optional.of(new Hit(rule, ip, 1, since, at, simulated));
        }
        if (++recorded % PURGE_EVERY == 0) {
            purgeOlderThan(at.minus(MAX_WINDOW));
        }
        ArrayDeque<Instant> stamps = windows.computeIfAbsent(rule + "|" + ip, k -> new ArrayDeque<>());
        stamps.addLast(at);
        while (stamps.size() > MAX_STAMPS_PER_KEY) {
            stamps.removeFirst();
        }
        long count = 0;
        Instant first = null;
        for (Instant t : stamps) {
            if (!t.isBefore(since) && !t.isAfter(at)) {
                count++;
                if (first == null || t.isBefore(first)) first = t;
            }
        }
        // pencereden çıkmış eski damgalar atılır (sıra bozuksa ortadakiler sayımdan zaten düşer)
        while (!stamps.isEmpty() && stamps.peekFirst().isBefore(since)) {
            stamps.removeFirst();
        }
        return count >= action.threshold() ? Optional.of(new Hit(rule, ip, count, since, first, simulated)) : Optional.empty();
    }

    /** Son olayı verilen zamandan eski olan anahtarları siler. */
    public synchronized void purgeOlderThan(Instant cutoff) {
        Iterator<ArrayDeque<Instant>> it = windows.values().iterator();
        while (it.hasNext()) {
            ArrayDeque<Instant> stamps = it.next();
            if (stamps.isEmpty() || stamps.peekLast().isBefore(cutoff)) {
                it.remove();
            }
        }
    }

    /** Tutulan (kural, IP) anahtarı sayısı. */
    public synchronized int size() {
        return windows.size();
    }
}
