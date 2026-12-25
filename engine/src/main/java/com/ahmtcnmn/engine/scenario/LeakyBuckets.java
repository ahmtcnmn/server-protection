package com.ahmtcnmn.engine.scenario;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;

import com.ahmtcnmn.engine.spec.BucketSpec;

/**
 * Leaky bucket sayacı (Madde 5a). Anahtar başına (kural + IP) kova: her dökümde seviye 1 artar, her leakspeed
 * sürede 1 azalır; seviye capacity'yi aşınca taşar, kova sıfırlanır ve blackhole süresince yeniden taşmaz.
 * Formül: level = max(0, level − (t − lastT) / leakspeed) + 1. distinct alanı verildiyse aynı değer kova boşalana
 * kadar tekrar sayılmaz.
 *
 * Agent canlıda ve Replay aynı sınıfı kullanır. Saf Java: zamanı çağıran verir (engine Instant.now() çağırmaz).
 * Bellek sınırlı (Madde 16.7): en fazla maxKeys anahtar (en uzun süre kullanılmayan atılır); anahtar başına seviye,
 * iki zaman ve en fazla 4 × capacity + 16 farklı değer. Log'a 200 bin sahte IP yazan saldırgan belleği dolduramaz.
 * Thread-safe.
 */
public final class LeakyBuckets {

    /** Kova taştı: pours = son sıfırlamadan bu yana sayılan döküm (distinct'te farklı değer), firstAt = ilk döküm. */
    public record Overflow(String rule, String key, int pours, Instant firstAt, Instant at) {}

    public static final int DEFAULT_MAX_KEYS = 50_000;
    private static final int PURGE_EVERY = 1_000;

    private static final class Bucket {
        double level;
        Instant last;
        Instant first;
        int pours;
        Instant blackholeUntil;
        LinkedHashSet<String> seen;
    }

    private final int maxKeys;
    private final LinkedHashMap<String, Bucket> buckets;
    private long poured;

    public LeakyBuckets() {
        this(DEFAULT_MAX_KEYS);
    }

    public LeakyBuckets(int maxKeys) {
        if (maxKeys < 1) throw new IllegalArgumentException("maxKeys >= 1 olmalı");
        this.maxKeys = maxKeys;
        this.buckets = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                return size() > LeakyBuckets.this.maxKeys;
            }
        };
    }

    /**
     * Bir eşleşmeyi kovaya döker; taştıysa Overflow döner. key: genelde kaynak IP (boş/unknown → sayılmaz).
     * distinctValue: spec.distinct() verildiyse o alanın değeri (null → bu satır sayılmaz).
     */
    public synchronized Optional<Overflow> pour(String rule, String key, String distinctValue, BucketSpec spec, Instant at) {
        if (rule == null || key == null || key.isBlank() || "unknown".equals(key) || spec == null || at == null) {
            return Optional.empty();
        }
        if (spec.distinct() != null && distinctValue == null) {
            return Optional.empty();
        }
        if (++poured % PURGE_EVERY == 0) {
            purgeIdle(at, spec);
        }
        Bucket b = buckets.computeIfAbsent(rule + "|" + key, k -> new Bucket());
        if (b.blackholeUntil != null && at.isBefore(b.blackholeUntil)) {
            return Optional.empty();
        }
        leak(b, spec, at);
        if (spec.distinct() != null) {
            if (b.seen == null) b.seen = new LinkedHashSet<>();
            if (!b.seen.add(distinctValue)) {
                return Optional.empty(); // aynı değer bu kovada zaten sayıldı
            }
            int maxSeen = 4 * spec.capacity() + 16;
            while (b.seen.size() > maxSeen) {
                Iterator<String> it = b.seen.iterator();
                it.next();
                it.remove();
            }
        }
        b.level += 1;
        b.pours++;
        if (b.first == null) b.first = at;
        if (b.level > spec.capacity()) {
            Overflow o = new Overflow(rule, key, b.pours, b.first, at);
            reset(b);
            b.blackholeUntil = at.plus(spec.blackhole());
            return Optional.of(o);
        }
        return Optional.empty();
    }

    private static void leak(Bucket b, BucketSpec spec, Instant at) {
        if (b.last != null) {
            long elapsed = Duration.between(b.last, at).toNanos();
            if (elapsed > 0) {
                b.level = Math.max(0, b.level - (double) elapsed / spec.leakspeed().toNanos());
            }
        }
        if (b.last == null || at.isAfter(b.last)) b.last = at;
        if (b.level == 0) reset(b); // kova boşaldı: distinct kümesi ve sayaç baştan
    }

    private static void reset(Bucket b) {
        b.level = 0;
        b.pours = 0;
        b.first = null;
        if (b.seen != null) b.seen.clear();
    }

    /** Boşalmış ve blackhole'u bitmiş kovaları siler (spec: boşalma süresini hesaplamak için o anki kural). */
    private void purgeIdle(Instant now, BucketSpec spec) {
        Duration drain = spec.leakspeed().multipliedBy(spec.capacity() + 1L);
        Iterator<Bucket> it = buckets.values().iterator();
        while (it.hasNext()) {
            Bucket b = it.next();
            boolean drained = b.last == null || b.last.plus(drain).isBefore(now);
            boolean holeOver = b.blackholeUntil == null || b.blackholeUntil.isBefore(now);
            if (drained && holeOver) it.remove();
        }
    }

    /** Tutulan kova sayısı. */
    public synchronized int size() {
        return buckets.size();
    }
}
