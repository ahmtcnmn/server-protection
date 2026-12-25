package com.ahmtcnmn.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.ahmtcnmn.engine.scenario.BucketStage;
import com.ahmtcnmn.engine.scenario.LeakyBuckets;
import com.ahmtcnmn.engine.spec.BucketSpec;

/** Madde 5a: kurallarda exclude ve bucket alanları, LeakyBuckets ve BucketStage. */
class BucketRuleTest {

    private static final String HEAD = "name: d\neventType: X_EVENT\nseverity: 3\nparsers: [nginx-access]\n"
            + "action: { mode: block, threshold: 1, window: 60s }\n";

    private static RuleSet load(String body) {
        return RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX, "detectors/d.yaml", HEAD + body));
    }

    private static String error(String body) {
        return assertThrows(RuleValidationException.class, () -> load(body)).getMessage();
    }

    private static String line(String ip, String url, int status) {
        return ip + " - - [24/Dec/2026:12:00:00 +0000] \"GET " + url + " HTTP/1.1\" " + status + " 0 \"-\" \"curl\"";
    }

    private static Optional<Detection> detect(RuleSet rules, String line) {
        ParsedLine p = rules.parser("nginx-access").orElseThrow().parse(line).orElseThrow();
        return rules.detectors().get(0).detect(p);
    }

    // ---- exclude

    @Test
    void excludeSuppressesMatch() {
        RuleSet r = load("field: url\npatterns: ['^/']\nexclude: ['\\.(css|js|png)($|\\?)']\n");
        assertTrue(detect(r, line("1.2.3.4", "/page", 200)).isPresent());
        assertFalse(detect(r, line("1.2.3.4", "/app.js?v=2", 200)).isPresent());
        assertEquals(List.of("\\.(css|js|png)($|\\?)"), r.detectors().get(0).spec().conditions().get(0).exclude());
    }

    @Test
    void excludeWorksInsideConditions() {
        RuleSet r = load("conditions:\n  - { field: url, patterns: ['^/'], exclude: ['^/favicon'] }\n"
                + "  - { field: status, patterns: ['^404$'] }\n");
        assertTrue(detect(r, line("1.2.3.4", "/x", 404)).isPresent());
        assertFalse(detect(r, line("1.2.3.4", "/favicon.ico", 404)).isPresent());
        assertFalse(detect(r, line("1.2.3.4", "/x", 200)).isPresent());
    }

    @Test
    void excludeIsValidatedLikePatterns() {
        assertTrue(error("field: url\npatterns: ['^/']\nexclude: ['(unclosed']\n").contains("exclude[0] geçersiz regex"));
        assertTrue(error("field: url\npatterns: ['^/']\nexclude: ['(a|a)*$']\n").contains("ReDoS"));
    }

    // ---- bucket alanı

    @Test
    void bucketIsParsed() {
        RuleSet r = load("field: url\npatterns: ['^/']\nbucket: { capacity: 15, leakspeed: 500ms, distinct: url }\n");
        BucketSpec b = r.detectors().get(0).spec().bucket();
        assertEquals(new BucketSpec(15, Duration.ofMillis(500), "url", Duration.ofMinutes(5)), b);
        RuleSet noBucket = load("field: url\npatterns: ['^/']\n");
        assertNull(noBucket.detectors().get(0).spec().bucket());
    }

    @Test
    void invalidBucketIsRejected() {
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 0, leakspeed: 1s }\n").contains("bucket.capacity"));
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 5, leakspeed: 1h30m }\n").contains("bucket.leakspeed"));
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 5, leakspeed: 2ms }\n").contains("10ms ile 1 saat"));
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 5, leakspeed: 1s, distinct: query }\n")
                .contains("'query' alanını üretmiyor"));
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 5, leakspeed: 1s, size: 3 }\n")
                .contains("bilinmeyen alan 'size'"));
        assertTrue(error("field: url\npatterns: [x]\nbucket: { capacity: 5, leakspeed: 1s, blackhole: 2d }\n")
                .contains("bucket.blackhole"));
    }

    // ---- LeakyBuckets

    private static final Instant T0 = Instant.parse("2026-12-24T12:00:00Z");
    private static final BucketSpec CAP3 = new BucketSpec(3, Duration.ofSeconds(10), null, Duration.ofMinutes(5));
    private static final BucketSpec CAP3_DISTINCT = new BucketSpec(3, Duration.ofSeconds(10), "url", Duration.ofMinutes(5));

    private static Instant t(double seconds) {
        return T0.plusMillis((long) (seconds * 1000));
    }

    @Test
    void overflowsAfterCapacityWithinShortTime() {
        LeakyBuckets b = new LeakyBuckets();
        for (int i = 0; i < 3; i++) assertFalse(b.pour("r", "1.2.3.4", null, CAP3, t(i)).isPresent());
        Optional<LeakyBuckets.Overflow> o = b.pour("r", "1.2.3.4", null, CAP3, t(3));
        assertTrue(o.isPresent(), "4. döküm (seviye ≈ 3,7 > 3) taşmalı");
        assertEquals(4, o.get().pours());
        assertEquals(t(0), o.get().firstAt());
    }

    @Test
    void slowTrafficLeaksAndNeverOverflows() {
        LeakyBuckets b = new LeakyBuckets();
        for (int i = 0; i < 100; i++) {
            assertFalse(b.pour("r", "1.2.3.4", null, CAP3, t(i * 10.0)).isPresent(), "10 sn'de 1 istek: kova her seferinde boşalır");
        }
    }

    @Test
    void distinctIgnoresRepeatedValues() {
        LeakyBuckets b = new LeakyBuckets();
        for (int i = 0; i < 50; i++) {
            assertFalse(b.pour("r", "1.2.3.4", "/same", CAP3_DISTINCT, t(i * 0.1)).isPresent(), "aynı url sayılmaz");
        }
        b.pour("r", "1.2.3.4", "/a", CAP3_DISTINCT, t(6));
        b.pour("r", "1.2.3.4", "/b", CAP3_DISTINCT, t(6.1));
        assertTrue(b.pour("r", "1.2.3.4", "/c", CAP3_DISTINCT, t(6.2)).isPresent(), "/same + /a + /b + /c = 4 farklı");
        assertFalse(b.pour("r", "1.2.3.4", null, CAP3_DISTINCT, t(7)).isPresent(), "distinct alanı yoksa sayılmaz");
    }

    @Test
    void blackholePreventsImmediateSecondOverflow() {
        LeakyBuckets b = new LeakyBuckets();
        for (int i = 0; i < 4; i++) b.pour("r", "1.2.3.4", null, CAP3, t(i * 0.1));
        for (int i = 0; i < 20; i++) {
            assertFalse(b.pour("r", "1.2.3.4", null, CAP3, t(1 + i * 0.1)).isPresent(), "blackhole (5 dk) içinde taşmaz");
        }
        for (int i = 0; i < 3; i++) b.pour("r", "1.2.3.4", null, CAP3, t(301 + i * 0.1));
        assertTrue(b.pour("r", "1.2.3.4", null, CAP3, t(301.4)).isPresent(), "blackhole bitince yeniden taşar");
    }

    @Test
    void bucketsAreSeparatePerRuleAndKey() {
        LeakyBuckets b = new LeakyBuckets();
        for (int i = 0; i < 3; i++) {
            b.pour("r", "1.1.1.1", null, CAP3, t(i));
            b.pour("r", "2.2.2.2", null, CAP3, t(i));
            b.pour("s", "1.1.1.1", null, CAP3, t(i));
        }
        assertTrue(b.pour("r", "1.1.1.1", null, CAP3, t(3)).isPresent());
        assertFalse(b.pour("x", "1.1.1.1", null, CAP3, t(3)).isPresent());
        assertFalse(b.pour("r", "unknown", null, CAP3, t(3)).isPresent());
    }

    @Test
    void twoHundredThousandFakeIpsStayBounded() {
        // Madde 16.7: CrowdSec 200 bin farklı IP'de 2 GB VM'de OOM oldu; burada anahtar sayısı sınırda kalır
        LeakyBuckets b = new LeakyBuckets(50_000);
        for (int i = 0; i < 200_000; i++) {
            b.pour("r", "10." + (i >> 16 & 255) + "." + (i >> 8 & 255) + "." + (i & 255), "/x" + i, CAP3_DISTINCT, t(i * 0.001));
        }
        assertTrue(b.size() <= 50_000, "kova sayısı: " + b.size());
    }

    // ---- BucketStage

    @Test
    void stagePassesNonBucketDetectionsAndSummarizesOverflow() {
        RuleSet r = RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX,
                "detectors/scan.yaml", HEAD.replace("name: d", "name: scan")
                        + "conditions:\n  - { field: url, patterns: ['^/'] }\n  - { field: status, patterns: ['^404$'] }\n"
                        + "bucket: { capacity: 2, leakspeed: 10s, distinct: url }\n",
                "detectors/plain.yaml", HEAD.replace("name: d", "name: plain") + "field: url\npatterns: ['UNION']\n"));
        BucketStage stage = new BucketStage();
        List<Detection> out = new ArrayList<>();
        String[] urls = {"/a", "/b", "/c?UNION"};
        for (int i = 0; i < urls.length; i++) {
            String l = line("1.2.3.4", urls[i], 404);
            ParsedLine p = r.parser("nginx-access").orElseThrow().parse(l).orElseThrow();
            List<Detection> raw = new ArrayList<>();
            for (CompiledDetector d : r.detectors()) d.detect(p).ifPresent(raw::add);
            out.addAll(stage.apply(r, p, raw, t(i)));
        }
        assertEquals(2, out.size(), "plain her eşleşmede geçer (1), scan yalnız taşınca (1): " + out);
        Detection scan = out.stream().filter(d -> d.rule().equals("scan")).findFirst().orElseThrow();
        assertEquals(BucketStage.PATTERN, scan.pattern());
        assertEquals("3 farklı url / 2 sn", scan.matched());
        assertEquals("url", scan.field());
    }
}
