package com.ahmtcnmn.engine.ml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * v2 birleşik skorun Python↔Java aynılığı (Madde 11): Java, altın URL'ler için test modelinin skorunu (onnxruntime-java)
 * ve site profili sinyallerini KENDİSİ hesaplar; 4 sinyal, birleşik skor ve belirleyen sinyal ml/profile.py ile aynı olmalı.
 */
class SiteProfileTest {

    private static List<String> lines(String resource) throws Exception {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                SiteProfileTest.class.getResourceAsStream(resource), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) if (!l.startsWith("#")) out.add(l);
        }
        return out;
    }

    private static byte[] bytes(String resource) throws Exception {
        return SiteProfileTest.class.getResourceAsStream(resource).readAllBytes();
    }

    @Test
    void signalsAndCombinedScoreMatchPython() throws Exception {
        List<String> rows = lines("/ml/golden-features.tsv").subList(1, 201);
        List<String> expected = lines("/ml/golden-combined.tsv");
        SiteProfile profile = SiteProfile.parse(bytes("/ml/test-combo-profile.json"));
        List<String> diffs = new ArrayList<>();
        try (OnnxModel model = OnnxModel.load(bytes("/ml/test-combo.onnx"))) {
            for (int i = 0; i < rows.size(); i++) {
                String[] c = rows.get(i).split("\t", -1);
                float score = model.score(HttpFeatures.of(c[0], c[1]));
                double[] sig = profile.signals(c[1], "", score);
                SiteProfile.Score comb = profile.combined(sig);
                String[] e = expected.get(i).split("\t");
                for (int k = 0; k < 4; k++) {
                    double ev = Double.parseDouble(e[k]);
                    if (Math.abs(sig[k] - ev) > 1e-5 * Math.max(1, Math.abs(ev))) {
                        diffs.add(c[1] + " " + SiteProfile.SIGNALS.get(k) + ": java " + sig[k] + ", python " + ev);
                    }
                }
                double ec = Double.parseDouble(e[4]);
                if (Math.abs(comb.value() - ec) > 1e-4 * Math.max(1, Math.abs(ec))) {
                    diffs.add(c[1] + " birleşik: java " + comb.value() + ", python " + ec);
                }
                if (!comb.signal().equals(e[5])) diffs.add(c[1] + " sinyal: java " + comb.signal() + ", python " + e[5]);
            }
        }
        assertTrue(diffs.isEmpty(), diffs.size() + " fark: " + diffs.subList(0, Math.min(8, diffs.size())));
    }

    @Test
    void pathTemplatingMatchesDocumentation() {
        assertEquals("/vehicles/{x}/jobs", SiteProfile.template("/vehicles/8/jobs"));
        assertEquals("/.well-known/acme-challenge/{x}", SiteProfile.template("/.well-known/acme-challenge/T65Ww_8Aj9tW-abcdefghijk"));
        assertEquals("/u/{x}", SiteProfile.template("/u/550e8400-e29b-41d4-a716-446655440000"));
        assertEquals("/blog/yazi-basligi", SiteProfile.template("/blog/yazi-basligi"));
        assertEquals("/a//b/", SiteProfile.template("/a//b/"));
    }

    @Test
    void invalidProfileIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> SiteProfile.parse("{\"version\": 9}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> SiteProfile.parse("bozuk".getBytes(StandardCharsets.UTF_8)));
    }
}
