package com.ahmtcnmn.engine.scenario;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.spec.BucketSpec;

/**
 * Tespit ile olay arasındaki kova aşaması (Madde 5a). Kovası olmayan kuralın tespiti aynen geçer. bucket'lı kuralın
 * tespiti IP başına kovaya dökülür; yalnız kova taşınca tek bir özet tespit çıkar ("16 farklı url / 42 sn").
 * Böylece her normal istek Manager'a olay olarak gitmez. Agent canlıda (zaman = gözlem anı) ve Replay (zaman = log
 * satırı) aynı sınıfı kullanır. Durumludur: kova durumu bu nesnede tutulur.
 */
public final class BucketStage {

    public static final String PATTERN = "bucket";

    private final LeakyBuckets buckets;

    public BucketStage() {
        this(new LeakyBuckets());
    }

    public BucketStage(LeakyBuckets buckets) {
        this.buckets = buckets;
    }

    public List<Detection> apply(RuleSet rules, ParsedLine line, List<Detection> raw, Instant at) {
        if (raw.isEmpty()) return raw;
        List<Detection> out = new ArrayList<>(raw.size());
        for (Detection d : raw) {
            BucketSpec bucket = bucketOf(rules, d.rule());
            if (bucket == null) {
                out.add(d);
                continue;
            }
            String distinct = bucket.distinct() == null ? null : line.field(bucket.distinct());
            Optional<LeakyBuckets.Overflow> o = buckets.pour(d.rule(), line.field("sourceIp"), distinct, bucket, at);
            o.ifPresent(ov -> out.add(new Detection(d.rule(), d.eventType(), d.severity(),
                    bucket.distinct() != null ? bucket.distinct() : d.field(), PATTERN, summary(ov, bucket))));
        }
        return out;
    }

    static String summary(LeakyBuckets.Overflow o, BucketSpec bucket) {
        long seconds = Math.max(0, Duration.between(o.firstAt(), o.at()).toSeconds());
        String what = bucket.distinct() != null ? " farklı " + bucket.distinct() : " istek";
        return o.pours() + what + " / " + seconds + " sn";
    }

    private static BucketSpec bucketOf(RuleSet rules, String rule) {
        if (rule == null) return null;
        for (CompiledDetector d : rules.detectors()) {
            if (d.name().equals(rule)) return d.spec().bucket();
        }
        return null;
    }

    /** Tutulan kova sayısı (izleme ve testler için). */
    public int size() {
        return buckets.size();
    }
}
