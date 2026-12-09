package com.ahmtcnmn.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.ActionSpec.Mode;
import com.ahmtcnmn.engine.spec.MetaSpec;
import com.ahmtcnmn.engine.spec.MetaSpec.CreatedBy;

class RuleLoaderTest {

    /** Geçerli test setinden bir dosyayı değiştirip yüklemeyi dener; beklenen hata mesajını döner. */
    private static String errorWhen(Consumer<Map<String, String>> change) {
        Map<String, String> files = TestRules.files();
        change.accept(files);
        return assertThrows(RuleValidationException.class, () -> RuleLoader.fromFiles(files)).getMessage();
    }

    private static final String ACTION = "action: { mode: block, threshold: 3, window: 60s }\n";

    private static String detector(String body) {
        return "name: d\neventType: X_EVENT\nseverity: 3\nparsers: [nginx-access]\n" + ACTION + body;
    }

    @Test
    void validSetLoads() {
        RuleSet rules = TestRules.ruleSet();
        assertEquals(2, rules.parsers().size());
        assertEquals(2, rules.detectors().size());
        assertEquals(64, rules.version().length());
    }

    @Test
    void invalidRegexIsRejectedWithFileName() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("patterns: ['(unclosed']")));
        assertTrue(msg.startsWith("detectors/bad.yaml"), msg);
        assertTrue(msg.contains("geçersiz regex"), msg);
    }

    @Test
    void unknownParserIsRejected() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("patterns: [x]").replace("nginx-access", "apache")));
        assertTrue(msg.contains("tanımsız parser 'apache'"), msg);
    }

    @Test
    void fieldMustBeProducedByEveryParser() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("field: query\npatterns: [x]")));
        assertTrue(msg.contains("'query' alanını üretmiyor"), msg);
    }

    @Test
    void unknownKeyIsRejected() {
        // yazım hatası sessizce yok sayılmasın: "pattern" yerine "patterns" olmalı
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("pattern: [x]")));
        assertTrue(msg.contains("bilinmeyen alan 'pattern'"), msg);
    }

    @Test
    void duplicateNamesAreRejected() {
        String msg = errorWhen(f -> f.put("detectors/copy.yaml", TestRules.SQLI));
        assertTrue(msg.contains("'sqli-test' adında başka bir detector var"), msg);
    }

    @Test
    void severityMustBeOneToFive() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("patterns: [x]").replace("severity: 3", "severity: 9")));
        assertTrue(msg.contains("severity 1 ile 5"), msg);
    }

    @Test
    void unknownTransformIsRejected() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("transforms: [base64]\npatterns: [x]")));
        assertTrue(msg.contains("bilinmeyen transform 'base64'"), msg);
    }

    @Test
    void javaObjectTagsAreRejected() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", "!!javax.script.ScriptEngineManager [!!java.net.URLClassLoader [[!!java.net.URL [\"http://x\"]]]]"));
        assertTrue(msg.contains("YAML okunamadı"), msg);
    }

    @Test
    void timeFormatNeedsTimeField() {
        String msg = errorWhen(f -> f.put("parsers/raw-line.yaml", TestRules.RAW + "timeFormat: \"yyyy\"\n"));
        assertTrue(msg.contains("'time' alanı yok"), msg);
    }

    @Test
    void parserNeedsNamedGroup() {
        String msg = errorWhen(f -> f.put("parsers/raw-line.yaml", "name: raw-line\nregex: '^(.+)$'\n"));
        assertTrue(msg.contains("named group"), msg);
    }

    @Test
    void versionChangesWithContentButNotWithLineEndings() {
        Map<String, String> files = TestRules.files();
        String v1 = RuleLoader.fromFiles(files).version();
        files.replaceAll((k, v) -> v.replace("\n", "\r\n"));
        assertEquals(v1, RuleLoader.fromFiles(files).version());
        files.put("detectors/sqli-test.yaml", TestRules.SQLI.replace("severity: 5", "severity: 4"));
        assertNotEquals(v1, RuleLoader.fromFiles(files).version());
    }

    @Test
    void loadsFromDirectoryAndIgnoresOtherFolders(@TempDir Path dir) throws IOException {
        for (Map.Entry<String, String> e : TestRules.files().entrySet()) {
            Path p = dir.resolve(e.getKey());
            Files.createDirectories(p.getParent());
            Files.writeString(p, e.getValue());
        }
        Files.createDirectories(dir.resolve("tests/sqli"));
        Files.writeString(dir.resolve("tests/sqli/expected.yaml"), "bu bir kural değil: [");
        Files.writeString(dir.resolve("detectors/README.txt"), "yok sayılır");

        RuleSet fromDir = RuleLoader.fromDirectory(dir);
        assertEquals(TestRules.ruleSet().version(), fromDir.version());
    }

    private static String detectorWithAction(String action) {
        return detector("patterns: [x]").replace(ACTION, action);
    }

    @Test
    void actionIsParsed() {
        CompiledDetector d = TestRules.ruleSet().detectors().stream()
                .filter(x -> x.name().equals("sqli-test")).findFirst().orElseThrow();
        assertEquals(new ActionSpec(Mode.BLOCK, 1, Duration.ofSeconds(60)), d.spec().action());

        RuleSet rules = RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX,
                "detectors/d.yaml", detectorWithAction("action: { mode: monitor, threshold: 5, window: 2h }\n")));
        assertEquals(new ActionSpec(Mode.MONITOR, 5, Duration.ofHours(2)), rules.detectors().get(0).spec().action());
    }

    @Test
    void actionIsRequired() {
        String msg = errorWhen(f -> f.put("detectors/bad.yaml", detectorWithAction("")));
        assertTrue(msg.contains("'action' zorunlu"), msg);
    }

    @Test
    void invalidActionIsRejected() {
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: ban, threshold: 1, window: 60s }\n"))).contains("block ya da monitor"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: block, threshold: 0, window: 60s }\n"))).contains("action.threshold"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: block, threshold: 1, window: 60 }\n"))).contains("'window' metin olmalı"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: block, threshold: 1, window: 1d }\n"))).contains("sayı ve birim"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: block, threshold: 1, window: 25h }\n"))).contains("en fazla 24 saat"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml",
                detectorWithAction("action: { mode: block, threshold: 1, window: 60s, ttl: 4h }\n"))).contains("bilinmeyen alan 'ttl'"));
    }

    // ---------------------------------------------------------------- conditions

    private static final String POST_PATCH = """
            conditions:
              - field: method
                patterns: ['^POST$']
              - field: url
                transforms: [urlDecode]
                patterns: ['(?i)action=vuln_upload']
            """;

    private static Detection detectWith(String detectorBody, String method, String url) {
        RuleSet rules = RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX,
                "detectors/d.yaml", detector(detectorBody)));
        String line = "203.0.113.7 - - [03/Nov/2026:14:00:00 +0300] \"" + method + " " + url + " HTTP/1.1\" 200 1 \"-\" \"x\"";
        return LogEngine.process(rules, line, List.of("nginx-access")).detections().stream().findFirst().orElse(null);
    }

    @Test
    void allConditionsMustMatch() {
        Detection d = detectWith(POST_PATCH, "POST", "/wp-admin/admin-ajax.php?action=vuln%5Fupload");
        assertNotNull(d);
        assertEquals("url", d.field(), "olayda son koşulun alanı gösterilir");
        assertEquals("action=vuln_upload", d.matched());
        assertNull(detectWith(POST_PATCH, "GET", "/wp-admin/admin-ajax.php?action=vuln_upload"), "method tutmadı");
        assertNull(detectWith(POST_PATCH, "POST", "/wp-admin/admin-ajax.php?action=heartbeat"), "url tutmadı");
    }

    @Test
    void shortFormBecomesSingleCondition() {
        CompiledDetector d = TestRules.ruleSet().detectors().stream()
                .filter(x -> x.name().equals("sqli-test")).findFirst().orElseThrow();
        assertEquals(1, d.spec().conditions().size());
        assertEquals("url", d.spec().conditions().get(0).field());
        assertEquals(List.of("urlDecode"), d.spec().conditions().get(0).transforms());
    }

    @Test
    void invalidConditionsAreRejected() {
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("field: url\n" + POST_PATCH)))
                .contains("conditions varken field/transforms/patterns yazılmaz"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("conditions: []\n")))
                .contains("conditions 1 ile 8"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("conditions:\n  - field: url\n")))
                .contains("conditions[0].patterns boş olamaz"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("conditions:\n  - field: body\n    patterns: [x]\n")))
                .contains("'body' alanını üretmiyor"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("conditions:\n  - field: url\n    pattern: [x]\n")))
                .contains("bilinmeyen alan 'pattern'"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("conditions:\n  - field: url\n    patterns: ['(x']\n")))
                .contains("conditions[0].patterns[0] geçersiz regex"));
    }

    // ---------------------------------------------------------------- meta

    @Test
    void metaIsParsedAndOptional() {
        String body = """
                meta:
                  cve: [CVE-2026-12345]
                  source: https://example.org/advisory/1
                  createdBy: AI_MANUAL
                  approvedBy: admin
                  createdAt: 2026-12-03
                patterns: [x]
                """;
        RuleSet rules = RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX, "detectors/d.yaml", detector(body)));
        assertEquals(new MetaSpec(List.of("CVE-2026-12345"), "https://example.org/advisory/1", CreatedBy.AI_MANUAL, "admin",
                LocalDate.of(2026, 12, 3)), rules.detectors().get(0).spec().meta());

        // tırnaklı tarih de olur; meta yoksa null
        RuleSet quoted = RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX,
                "detectors/d.yaml", detector("meta: { createdAt: '2026-12-03' }\npatterns: [x]")));
        assertEquals(LocalDate.of(2026, 12, 3), quoted.detectors().get(0).spec().meta().createdAt());
        assertNull(TestRules.ruleSet().detectors().get(0).spec().meta());
    }

    @Test
    void invalidMetaIsRejected() {
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("meta: { cve: [CVE-26-1] }\npatterns: [x]")))
                .contains("meta.cve"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("meta: { source: 'http://x' }\npatterns: [x]")))
                .contains("meta.source"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("meta: { createdBy: GPT }\npatterns: [x]")))
                .contains("meta.createdBy"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("meta: { createdAt: dün }\npatterns: [x]")))
                .contains("YYYY-MM-DD"));
        assertTrue(errorWhen(f -> f.put("detectors/bad.yaml", detector("meta: { author: x }\npatterns: [x]")))
                .contains("bilinmeyen alan 'author'"));
    }

    // ---------------------------------------------------------------- ReDoS

    @Test
    void catastrophicPatternsAreRejected() {
        // Java 21 (a+)+ ve ^(\w+\s?)*$ kalıplarını kendisi hızlandırıyor; bunlar Java'da gerçekten yavaş olanlar
        for (String evil : new String[] {"(a|a)*$", "(.*a){12}$", "(a+a+)+y", "a*a*a*a*a*b", ".*a.*=", "(?i).*select.*from"}) {
            long start = System.nanoTime();
            String msg = errorWhen(f -> f.put("detectors/bad.yaml", detector("patterns: ['" + evil + "']")));
            assertTrue(msg.contains("ReDoS"), evil + " → " + msg);
            assertTrue(System.nanoTime() - start < 2_000_000_000L, evil + " kontrolü çok uzun sürdü");
        }
    }

    @Test
    void boundedPatternsPassSafetyCheck() {
        for (String ok : new String[] {"(?i)select.{0,100}from", "(?i)<script[^>]*>", "(\\.\\./)+", "(?i)union\\s+(all\\s+)?select",
                "(--|#|/\\*)", "^POST$", "(?i)\\b(sleep|benchmark)\\s*\\("}) {
            RuleLoader.fromFiles(Map.of("parsers/nginx-access.yaml", TestRules.NGINX, "detectors/d.yaml",
                    detector("patterns: ['" + ok + "']")));
        }
    }

    @Test
    void realRulesPassSafetyCheckQuickly() {
        long start = System.nanoTime();
        RuleLoader.fromDirectory(Path.of("../rules"));
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue(ms < 2000, "Gerçek kural setinin yüklenmesi " + ms + " ms sürdü");
    }

    @Test
    void missingDirectoryIsReported(@TempDir Path dir) {
        assertThrows(RuleValidationException.class, () -> RuleLoader.fromDirectory(dir.resolve("yok")));
    }

    @Test
    void ruleFilePathMustStayInsideRulesFolders() {
        assertTrue(RuleLoader.isRuleFilePath("detectors/sqli-basic.yaml"));
        assertTrue(RuleLoader.isRuleFilePath("parsers/raw-line.yml"));
        for (String bad : new String[] {"../etc/cron.d/x.yaml", "detectors/../../x.yaml", "/etc/x.yaml",
                "detectors/sub/x.yaml", "tests/x.yaml", "detectors/x.sh", "detectors/.hidden.yaml", "detectors\\x.yaml"}) {
            org.junit.jupiter.api.Assertions.assertFalse(RuleLoader.isRuleFilePath(bad), bad);
        }
    }
}
