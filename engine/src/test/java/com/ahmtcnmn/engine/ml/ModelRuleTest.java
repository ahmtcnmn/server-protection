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

import com.ahmtcnmn.engine.CompiledDetector;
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
        assertTrue(error(f).contains("model kuralında field/patterns kısa biçimi yazılmaz"));
    }

    @Test
    void conditionsArePrefilterForModelRule() throws Exception {
        // 5d: statik dosyalar modele hiç girmez; koşullar regex aşamasında tespit ÜRETMEZ (yalnız ön filtre)
        Map<String, String> f = files("1");   // eşik 1: her satır anomali (skor < 1)
        f.put("detectors/anomaly-test.yaml", detector("1") + "conditions:\n  - field: url\n    patterns: ['^/']\n"
                + "    exclude: ['(?i)^[^?]*\\.(js|css|png)($|\\?)']\n");
        RuleSet r = RuleLoader.fromFiles(f);
        CompiledDetector d = r.detectors().get(0);
        ParsedLine page = parse(r, "/sayfa?a=1");
        ParsedLine asset = parse(r, "/wp-includes/x.js?ver=6");
        assertFalse(d.detect(page).isPresent(), "model kuralı regex aşamasında olay üretmez");
        assertTrue(d.passes(page));
        assertFalse(d.passes(asset));
        try (ModelStage stage = new ModelStage()) {
            assertEquals(1, stage.apply(r, page).size());
            assertTrue(stage.apply(r, asset).isEmpty(), "hariç tutulan statik dosya skorlanmaz");
        }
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

    // ---- v2: birleşik model (IF + site profili)

    static Map<String, String> comboFiles(String threshold) throws Exception {
        Map<String, String> f = new HashMap<>();
        f.put("parsers/nginx-access.yaml", NGINX);
        f.put("models/test-combo.onnx", Base64.getEncoder().encodeToString(
                ModelRuleTest.class.getResourceAsStream("/ml/test-combo.onnx").readAllBytes()));
        f.put("models/test-combo.json", new String(ModelRuleTest.class.getResourceAsStream("/ml/test-combo.json").readAllBytes(), StandardCharsets.UTF_8));
        f.put("models/test-combo-profile.json", new String(
                ModelRuleTest.class.getResourceAsStream("/ml/test-combo-profile.json").readAllBytes(), StandardCharsets.UTF_8));
        f.put("detectors/anomaly-test.yaml", detector(threshold).replace("test-iforest", "test-combo"));
        return f;
    }

    @Test
    void combinedModelNeedsValidProfile() throws Exception {
        RuleSet r = RuleLoader.fromFiles(comboFiles("2.5"));
        assertTrue(r.profile("test-combo").isPresent());
        assertFalse(r.profile("test-iforest").isPresent());

        Map<String, String> f = comboFiles("2.5");
        f.remove("models/test-combo-profile.json");
        assertTrue(error(f).contains("site profili yok"));

        f = comboFiles("2.5");
        f.put("models/test-combo-profile.json", f.get("models/test-combo-profile.json").replace("\"version\":1", "\"version\":1 "));
        assertTrue(error(f).contains("sha256 meta'dakiyle uyuşmuyor"));

        f = comboFiles("2.5");
        f.put("models/orphan-profile.json", "{}");
        assertTrue(error(f).contains("profilin modeli yok"));

        assertTrue(error(comboFiles("-0.1")).contains("birleşik model için model.threshold 0 ile 100"), "v1 eşiği v2'de geçersiz");
    }

    @Test
    void modelStageUsesCombinedScore() throws Exception {
        try (ModelStage stage = new ModelStage()) {
            RuleSet low = RuleLoader.fromFiles(comboFiles("0.0001"));
            List<Detection> d = stage.apply(low, parse(low, "/x?a=%27%22%3C%3E" + "z".repeat(200)));
            assertEquals(1, d.size(), "çok garip istek düşük eşikte anomali");
            assertTrue(d.get(0).matched().matches("skor \\d+\\.\\d{2} > 0\\.00 \\((iforest|ngram_mean|ngram_unseen|length)\\)"), d.get(0).matched());
            RuleSet high = RuleLoader.fromFiles(comboFiles("100"));
            assertTrue(stage.apply(high, parse(high, "/x?a=1")).isEmpty());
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
