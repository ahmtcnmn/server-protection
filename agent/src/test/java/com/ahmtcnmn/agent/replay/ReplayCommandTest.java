package com.ahmtcnmn.agent.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Replay modu (Madde 9): repodaki rules/ ile, Spring'siz, dış etki olmadan. */
class ReplayCommandTest {

    private static final Path RULES = Path.of("../rules");

    @TempDir
    Path tmp;

    private static String line(String ip, String time, String url) {
        return ip + " - - [24/Dec/2026:" + time + " +0000] \"GET " + url + " HTTP/1.1\" 200 0 \"-\" \"curl\"";
    }

    private record Result(int code, String out, String json) {}

    private Result replay(List<String> lines, String... extra) throws Exception {
        Path log = tmp.resolve("access.log");
        Files.write(log, lines, StandardCharsets.UTF_8);
        Path report = tmp.resolve("report.json");
        String[] base = {"--replay", log.toString(), "--rules", RULES.toString(), "--ban-duration", "5m",
                "--report", report.toString()};
        String[] args = new String[base.length + extra.length];
        System.arraycopy(base, 0, args, 0, base.length);
        System.arraycopy(extra, 0, args, base.length, extra.length);
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int code = ReplayCommand.run(args, new PrintStream(buf, true, StandardCharsets.UTF_8));
        String json = Files.exists(report) ? Files.readString(report) : "";
        return new Result(code, buf.toString(StandardCharsets.UTF_8), json);
    }

    @Test
    void simulatesLiveDecisions() throws Exception {
        Result r = replay(List.of(
                line("1.1.1.1", "12:00:00", "/?id=1%20UNION%20SELECT%201"),   // 1: sqli-strong → ban (5 dk)
                line("1.1.1.1", "12:00:10", "/?id=1%20UNION%20SELECT%202"),   // 2: banlı → engellenirdi, olay yok
                line("1.1.1.1", "12:00:20", "/normal"),                       // 3: banlı → engellenirdi
                line("2.2.2.2", "12:01:00", "/?id=1--"),                      // 4: sqli-comment 1/3
                line("2.2.2.2", "12:01:20", "/?id=2--"),                      // 5: 2/3
                line("2.2.2.2", "12:01:40", "/?id=3--"),                      // 6: 3/3 → ban
                line("127.0.0.1", "12:02:00", "/?id=1%20UNION%20SELECT%201"), // 7: allowlist → ban yok
                "bozuk satır",                                                // 8: ayrıştırılamaz
                line("1.1.1.1", "12:05:01", "/?id=1%20UNION%20SELECT%203"))); // 9: ban bitti → yeni ban
        assertEquals(0, r.code(), r.out());
        String j = r.json();
        assertTrue(j.contains("\"lines\": 9"), j);
        assertTrue(j.contains("\"parseErrors\": 1"), j);
        assertTrue(j.contains("\"blockedRequests\": 2"), j);
        assertTrue(j.contains("\"allowlistedHits\": 1"), j);
        assertTrue(j.contains("\"bannedIps\": 2"), j);
        assertTrue(j.contains("\"sqli-strong\": {\"events\": 3, \"thresholdHits\": 3, \"bans\": 2"), j);
        assertTrue(j.contains("\"sqli-comment\": {\"events\": 3, \"thresholdHits\": 1, \"bans\": 1"), j);
        assertTrue(j.contains("\"blockedAfter\": 2"), j);
        assertTrue(j.contains("\"firstTime\": \"2026-12-24T12:00:00Z\""), j);
        // konsol özetinde IP yazılmaz (yalnız raporda)
        assertTrue(!r.out().contains("1.1.1.1") && !r.out().contains("2.2.2.2"), r.out());
    }

    @Test
    void labeledLinesGetPrecisionRecall() throws Exception {
        Path labels = tmp.resolve("labels.tsv");
        Files.write(labels, List.of("satir\tetiket", "1\tattack", "2\tnormal", "3\tattack", "4\tnormal"));
        Result r = replay(List.of(
                line("10.0.0.1", "12:00:00", "/?id=1%20UNION%20SELECT%201"), // saldırı, anında yakalanır
                line("10.0.0.2", "12:00:01", "/blog/yazi"),                   // normal
                line("10.0.0.3", "12:00:02", "/?id=1--"),                     // saldırı, yalnız eşikli kural
                line("10.0.0.4", "12:00:03", "/files/rapor-2024--son.pdf")),  // normal ama sqli-comment'e takılır
                "--labels", labels.toString());
        assertEquals(0, r.code(), r.out());
        assertTrue(r.json().contains("\"instant\": {\"tp\": 1, \"fp\": 0, \"fn\": 1, \"tn\": 2"), r.json());
        assertTrue(r.json().contains("\"threshold\": {\"tp\": 2, \"fp\": 1, \"fn\": 0, \"tn\": 1"), r.json());
    }

    @Test
    void bucketRuleOverflowsOncePerBurst() throws Exception {
        // http-404-scan (repoda block 2026-12-27'den beri, capacity 15, distinct url): 16 farklı 404 → tek olay, tek ban
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (int i = 0; i < 16; i++) {
            String l = line("3.3.3.3", "12:00:0" + (i / 4), "/probe-" + i).replace("\" 200 ", "\" 404 ");
            lines.add(l);
        }
        lines.add(line("4.4.4.4", "12:00:05", "/missing").replace("\" 200 ", "\" 404 ")); // tek 404: taşmaz
        lines.add(line("3.3.3.3", "12:00:06", "/probe-99").replace("\" 200 ", "\" 404 ")); // banlı IP: engellenir, kovaya girmez
        Result r = replay(lines);
        assertEquals(0, r.code(), r.out());
        String j = r.json();
        assertTrue(j.contains("\"http-404-scan\": {\"events\": 1, \"thresholdHits\": 1, \"bans\": 1, \"simulatedBans\": 0"), j);
        assertTrue(j.contains("\"samples\": [\"16: 16 farklı url / 3 sn\"]"), j);
        assertTrue(j.contains("\"blockedRequests\": 1"), "gerçek ban sonraki isteği engeller: " + j);
    }

    @Test
    void modelRuleFeedsBucketAndSimulates() throws Exception {
        // Madde 11: model kuralı (eşik 1 → her istek "anormal") + kova (3. anomalide taşar) + simulate
        Path rules = tmp.resolve("rules");
        Files.createDirectories(rules.resolve("parsers"));
        Files.createDirectories(rules.resolve("detectors"));
        Files.createDirectories(rules.resolve("models"));
        try (var s = Files.list(RULES.resolve("parsers"))) {
            for (Path p : s.toList()) Files.copy(p, rules.resolve("parsers").resolve(p.getFileName()));
        }
        Path res = Path.of("../engine/src/test/resources/ml");
        Files.copy(res.resolve("test-iforest.onnx"), rules.resolve("models/test-iforest.onnx"));
        Files.copy(res.resolve("test-iforest.json"), rules.resolve("models/test-iforest.json"));
        Files.writeString(rules.resolve("detectors/anomaly-test.yaml"), """
                name: anomaly-test
                eventType: ANOMALY
                severity: 3
                parsers: [nginx-access-body, nginx-access]
                model: { name: test-iforest, threshold: 1 }
                bucket: { capacity: 2, leakspeed: 30s }
                action: { mode: simulate, threshold: 1, window: 60s }
                """);
        Path log = tmp.resolve("ml.log");
        Files.write(log, List.of(
                line("5.5.5.5", "12:00:00", "/a"), line("5.5.5.5", "12:00:01", "/b"),
                line("5.5.5.5", "12:00:02", "/c"), line("5.5.5.5", "12:00:03", "/d")), StandardCharsets.UTF_8);
        Path report = tmp.resolve("ml.json");
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int code = ReplayCommand.run(new String[] {"--replay", log.toString(), "--rules", rules.toString(),
                "--report", report.toString()}, new PrintStream(buf, true, StandardCharsets.UTF_8));
        String j = Files.readString(report);
        assertEquals(0, code, buf.toString(StandardCharsets.UTF_8));
        assertTrue(!j.contains("MODEL:"), "model yüklenebilmeli: " + j);
        assertTrue(j.contains("\"anomaly-test\": {\"events\": 1, \"thresholdHits\": 1, \"bans\": 0, \"simulatedBans\": 1"), j);
        assertTrue(j.contains("\"samples\": [\"3: 3 istek / 2 sn\"]"), "kova 3. anomalide taştı: " + j);
    }

    @Test
    void badUsageReturnsTwo() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buf, true, StandardCharsets.UTF_8);
        assertEquals(2, ReplayCommand.run(new String[] {"--replay", tmp.resolve("yok.log").toString()}, out));
        assertEquals(2, ReplayCommand.run(new String[] {"--replay"}, out));
        Path log = Files.writeString(tmp.resolve("a.log"), "x\n");
        assertEquals(2, ReplayCommand.run(new String[] {"--replay", log.toString(), "--ban-duration", "1y"}, out));
        assertEquals(2, ReplayCommand.run(new String[] {"--replay", log.toString(), "--parsers", "yok-parser",
                "--rules", RULES.toString()}, out));
    }

    @Test
    void requestedOnlyWithFlag() {
        assertTrue(ReplayCommand.requested(new String[] {"--replay", "x"}));
        assertTrue(!ReplayCommand.requested(new String[] {"--server.port=1"}));
    }
}
