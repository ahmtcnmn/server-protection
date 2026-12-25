package com.ahmtcnmn.engine.ml;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;
import com.ahmtcnmn.engine.RuleLoader;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.RuleValidationException;
import com.ahmtcnmn.engine.spec.ModelSpec;

/** Madde 11: model dosyalarının kural setine girişi (Manager doğrulaması) ve ModelStage (Agent/Replay). */
class ModelRuleTest {

    static final String NGINX = """
            name: nginx-access
            regex: '^(?<sourceIp>\\S+) \\S+ \\S+ \\[(?<time>[^\\]]+)\\] "(?<method>[A-Z]+) (?<url>\\S+)(?: HTTP/[\\d.]+)?" (?<status>\\d{3}) \\S+(?: "(?<referer>[^"]*)" "(?<userAgent>[^"]*)")?'
            timeFormat: "dd/MMM/yyyy:HH:mm:ss Z"
            """;

    static byte[] onnx() throws Exception {
        return ModelRuleTest.class.getResourceAsStream("/ml/test-iforest.onnx").readAllBytes();
    }

    static String meta() throws Exception {
        return new String(ModelRuleTest.class.getResourceAsStream("/ml/test-iforest.json").readAllBytes(), StandardCharsets.UTF_8);
    }

    static String detector(String threshold) {
        return "name: anomaly-test\neventType: ANOMALY\nseverity: 3\nparsers: [nginx-access]\n"
                + "model: { name: test-iforest, threshold: " + threshold + " }\n"
                + "action: { mode: simulate, threshold: 1, window: 60s }\n";
    }

    static Map<String, String> files(String threshold) throws Exception {
        Map<String, String> f = new HashMap<>();
        f.put("parsers/nginx-access.yaml", NGINX);
        f.put("models/test-iforest.onnx", Base64.getEncoder().encodeToString(onnx()));
        f.put("models/test-iforest.json", meta());
        f.put("detectors/anomaly-test.yaml", detector(threshold));
        return f;
    }

    private static String error(Map<String, String> f) {
        return assertThrows(RuleValidationException.class, () -> RuleLoader.fromFiles(f)).getMessage();
    }

    @Test
    void modelRuleLoads() throws Exception {
        RuleSet r = RuleLoader.fromFiles(files("-0.05"));
        assertEquals(new ModelSpec("test-iforest", -0.05), r.detectors().get(0).spec().model());
        assertTrue(r.detectors().get(0).spec().conditions().isEmpty());
        assertArrayEquals(onnx(), r.model("test-iforest").orElseThrow());
        assertTrue(r.summary().endsWith(", 1 model"), r.summary());
    }

    @Test
    void modelIsValidatedWithoutRunningIt() throws Exception {
        Map<String, String> f = files("-0.05");
        f.remove("models/test-iforest.json");
        assertTrue(error(f).contains("meta dosyası yok"));

        f = files("-0.05");
        f.put("models/test-iforest.json", meta().replace("\"featureVersion\": 1", "\"featureVersion\": 99"));
        assertTrue(error(f).contains("featureVersion 99"));

        f = files("-0.05");
        f.put("models/test-iforest.json", meta().replaceAll("\"sha256\": \"[0-9a-f]+\"", "\"sha256\": \"00\""));
        assertTrue(error(f).contains("sha256 model dosyasıyla uyuşmuyor"));

        f = files("-0.05");
        f.put("models/test-iforest.onnx", "%%% base64 değil");
        assertTrue(error(f).contains("base64 değil"));

        f = files("-0.05");
        f.remove("models/test-iforest.onnx");
        assertTrue(error(f).contains("modelin kendisi yok"));
    }

    @Test
    void modelRuleSchemaIsValidated() throws Exception {
        Map<String, String> f = files("-0.05");
        f.put("detectors/anomaly-test.yaml", detector("-0.05").replace("test-iforest", "yok-model"));
        assertTrue(error(f).contains("models/yok-model.onnx yok"));

        f = files("2");
        assertTrue(error(f).contains("model.threshold -1 ile 1"));

        f = files("-0.05");
        f.put("detectors/anomaly-test.yaml", detector("-0.05") + "field: url\npatterns: [x]\n");
        assertTrue(error(f).contains("model kuralında field/patterns/conditions yazılmaz"));
    }

    @Test
    void modelPathsAreSafe() {
        assertTrue(RuleLoader.isRuleFilePath("models/csic-iforest.onnx"));
        assertTrue(RuleLoader.isRuleFilePath("models/csic-iforest.json"));
        assertFalse(RuleLoader.isRuleFilePath("models/../x.onnx"));
        assertFalse(RuleLoader.isRuleFilePath("models/x.exe"));
        assertFalse(RuleLoader.isRuleFilePath("models/sub/x.onnx"));
        assertFalse(RuleLoader.isRuleFilePath("models/X.onnx"));
    }

    @Test
    void directoryRoundTripKeepsModelBinary(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("parsers"));
        Files.createDirectories(dir.resolve("detectors"));
        Files.createDirectories(dir.resolve("models"));
        Files.writeString(dir.resolve("parsers/nginx-access.yaml"), NGINX);
        Files.writeString(dir.resolve("detectors/anomaly-test.yaml"), detector("-0.05"));
        Files.write(dir.resolve("models/test-iforest.onnx"), onnx());
        Files.writeString(dir.resolve("models/test-iforest.json"), meta());
        Map<String, String> read = RuleLoader.readDirectory(dir);
        assertEquals(Base64.getEncoder().encodeToString(onnx()), read.get("models/test-iforest.onnx"));
        assertArrayEquals(onnx(), RuleLoader.toDiskBytes("models/test-iforest.onnx", read.get("models/test-iforest.onnx")));
        assertEquals(RuleLoader.fromFiles(files("-0.05")).version(), RuleLoader.fromDirectory(dir).version(),
                "diskten ve Manager haritasından aynı sürüm");
    }

    private static ParsedLine parse(RuleSet r, String url) {
        String line = "1.2.3.4 - - [24/Dec/2026:12:00:00 +0000] \"GET " + url + " HTTP/1.1\" 200 0 \"-\" \"curl\"";
        return r.parser("nginx-access").orElseThrow().parse(line).orElseThrow();
    }

    @Test
    void modelStageDetectsBelowThreshold() throws Exception {
        try (ModelStage stage = new ModelStage()) {
            RuleSet always = RuleLoader.fromFiles(files("1"));   // her skor < 1 → her istek "anormal"
            List<Detection> d = stage.apply(always, parse(always, "/index.php?id=1"));
            assertEquals(1, d.size());
            assertEquals("anomaly-test", d.get(0).rule());
            assertEquals(ModelStage.PATTERN, d.get(0).pattern());
            assertTrue(d.get(0).matched().matches("skor -?\\d\\.\\d{4} < 1\\.0000"), d.get(0).matched());

            RuleSet never = RuleLoader.fromFiles(files("-1"));   // hiçbir skor < -1 değil
            assertTrue(stage.apply(never, parse(never, "/index.php?id=1")).isEmpty(), "kural seti değişince model yenilenir");
            assertEquals(null, stage.lastError());
        }
    }

    @Test
    void brokenModelDoesNotCrashStage() throws Exception {
        Map<String, String> f = files("1");
        byte[] junk = "bozuk model".getBytes(StandardCharsets.UTF_8);
        f.put("models/test-iforest.onnx", Base64.getEncoder().encodeToString(junk));
        f.put("models/test-iforest.json", meta().replaceAll("\"sha256\": \"[0-9a-f]+\"",
                "\"sha256\": \"" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(junk)) + "\""));
        RuleSet r = RuleLoader.fromFiles(f); // Manager doğrulaması geçer (modeli çalıştırmaz)
        try (ModelStage stage = new ModelStage()) {
            assertTrue(stage.apply(r, parse(r, "/x")).isEmpty());
            assertTrue(stage.lastError().contains("test-iforest"), stage.lastError());
        }
    }
}
