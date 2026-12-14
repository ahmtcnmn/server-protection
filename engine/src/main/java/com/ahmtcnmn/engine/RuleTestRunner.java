package com.ahmtcnmn.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Bir detector'ın ya da sanal yamanın test dosyasını (rules/tests/{detectors,virtual-patches}/&lt;ad&gt;.yaml) çalıştırır.
 * Manager'ın sanal yama test kapısı (Madde 17.6) bunu kullanır; biçim RulesDirectoryTest ile aynı:
 *   detector: &lt;ad&gt;
 *   match:   [{name, line, matched?}]   yakalanmalı
 *   noMatch: [{name, line}]             yakalanmamalı
 *   knownFalsePositives: [{name, line}] bugün yakalanıyor (bilinçli)
 */
public final class RuleTestRunner {

    public enum Kind { MATCH, NO_MATCH, KNOWN_FALSE_POSITIVE }

    public record CaseResult(Kind kind, String name, boolean passed, String message) {}

    /** cases boşsa ya da error doluysa test başarısızdır. */
    public record Report(String detector, List<CaseResult> cases, String error) {
        public boolean passed() {
            return error == null && !cases.isEmpty() && cases.stream().allMatch(CaseResult::passed);
        }

        public long failedCount() {
            return cases.stream().filter(c -> !c.passed()).count();
        }
    }

    /** Satır sayısı sınırı: test dosyası panelden yapıştırılır. */
    static final int MAX_CASES = 200;

    private RuleTestRunner() {}

    public static Report run(RuleSet rules, String testFileName, String testYaml) {
        Map<?, ?> doc;
        try {
            doc = RuleLoader.loadYaml(testFileName, testYaml);
        } catch (RuleValidationException e) {
            return new Report(null, List.of(), e.getMessage());
        }
        Object nameValue = doc.get("detector");
        if (!(nameValue instanceof String name)) {
            return new Report(null, List.of(), testFileName + ": 'detector: <ad>' alanı gerekli");
        }
        CompiledDetector detector = rules.detectors().stream().filter(d -> d.name().equals(name)).findFirst().orElse(null);
        if (detector == null) {
            return new Report(name, List.of(), testFileName + ": kural setinde " + name + " adında kural yok");
        }
        List<Map<?, ?>> match, noMatch, known;
        try {
            match = maps(doc.get("match"));
            noMatch = maps(doc.get("noMatch"));
            known = maps(doc.get("knownFalsePositives"));
        } catch (ClassCastException e) {
            return new Report(name, List.of(), testFileName + ": match/noMatch/knownFalsePositives {name, line} listesi olmalı");
        }
        if (match.isEmpty() || noMatch.isEmpty()) {
            return new Report(name, List.of(), testFileName + ": en az bir match ve bir noMatch örneği gerekli");
        }
        if (match.size() + noMatch.size() + known.size() > MAX_CASES) {
            return new Report(name, List.of(), testFileName + ": en fazla " + MAX_CASES + " örnek");
        }
        List<CaseResult> results = new ArrayList<>();
        for (Map<?, ?> c : match) {
            String line = str(c.get("line"));
            Detection d = detect(rules, detector, line);
            String expected = str(c.get("matched"));
            if (d == null) {
                results.add(new CaseResult(Kind.MATCH, str(c.get("name")), false, "yakalanmadı: " + line));
            } else if (expected != null && !expected.equals(d.matched())) {
                results.add(new CaseResult(Kind.MATCH, str(c.get("name")), false,
                        "eşleşen metin '" + d.matched() + "', beklenen '" + expected + "'"));
            } else {
                results.add(new CaseResult(Kind.MATCH, str(c.get("name")), true, null));
            }
        }
        for (Map<?, ?> c : noMatch) {
            Detection d = detect(rules, detector, str(c.get("line")));
            results.add(new CaseResult(Kind.NO_MATCH, str(c.get("name")), d == null,
                    d == null ? null : "yanlışlıkla yakalandı (" + d.pattern() + " → '" + d.matched() + "')"));
        }
        for (Map<?, ?> c : known) {
            Detection d = detect(rules, detector, str(c.get("line")));
            results.add(new CaseResult(Kind.KNOWN_FALSE_POSITIVE, str(c.get("name")), d != null,
                    d != null ? null : "artık yakalanmıyor: örneği noMatch'e taşıyın"));
        }
        return new Report(name, List.copyOf(results), null);
    }

    /** Gerçek log satırlarını (replay) kuraldan geçirir; yakalanan satırları döner (yanlış alarm adayları). */
    public static List<String> replay(RuleSet rules, String detectorName, Collection<String> lines) {
        CompiledDetector detector = rules.detectors().stream().filter(d -> d.name().equals(detectorName)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Tanımsız kural: " + detectorName));
        List<String> hits = new ArrayList<>();
        for (String line : lines) {
            if (detect(rules, detector, line) != null) hits.add(line);
        }
        return hits;
    }

    /** Satırı detector'ın kendi parser'larından geçirir; bu detector'ın sonucunu döner (yoksa null). */
    static Detection detect(RuleSet rules, CompiledDetector detector, String line) {
        if (line == null) return null;
        LogEngine.Result r = LogEngine.process(rules, line, detector.spec().parsers());
        return r.detections().stream().filter(d -> d.rule().equals(detector.name())).findFirst().orElse(null);
    }

    private static List<Map<?, ?>> maps(Object value) {
        if (value == null) return List.of();
        List<Map<?, ?>> result = new ArrayList<>();
        for (Object o : (List<?>) value) {
            result.add((Map<?, ?>) o);
        }
        return result;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
