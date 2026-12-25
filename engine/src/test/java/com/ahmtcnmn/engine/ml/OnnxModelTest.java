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
 * Uçtan uca Python↔Java aynılığı (Madde 11): Java, altın dosyadaki URL'lerden feature'ları KENDİSİ hesaplar
 * (HttpFeatures), aynı test modelini (test-iforest.onnx) onnxruntime-java ile çalıştırır; skorlar Python'daki
 * onnxruntime skorlarıyla (golden-scores.tsv) aynı olmalı. Böylece feature + model zinciri birlikte sınanır.
 */
class OnnxModelTest {

    private static List<String> lines(String resource) throws Exception {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                OnnxModelTest.class.getResourceAsStream(resource), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) if (!l.startsWith("#")) out.add(l);
        }
        return out;
    }

    @Test
    void javaScoresMatchPython() throws Exception {
        byte[] onnx = OnnxModelTest.class.getResourceAsStream("/ml/test-iforest.onnx").readAllBytes();
        List<String> rows = lines("/ml/golden-features.tsv").subList(1, 201); // başlık atılır
        List<String> expected = lines("/ml/golden-scores.tsv");
        assertEquals(rows.size(), expected.size());

        float[][] batch = new float[rows.size()][];
        for (int i = 0; i < rows.size(); i++) {
            String[] c = rows.get(i).split("\t", -1);
            batch[i] = HttpFeatures.of(c[0], c[1]);
        }
        try (OnnxModel model = OnnxModel.load(onnx)) {
            float[] scores = model.score(batch);
            List<String> diffs = new ArrayList<>();
            for (int i = 0; i < scores.length; i++) {
                float e = Float.parseFloat(expected.get(i));
                if (Math.abs(scores[i] - e) > 1e-5f) diffs.add(rows.get(i).split("\t")[1] + ": java " + scores[i] + ", python " + e);
            }
            assertTrue(diffs.isEmpty(), diffs.size() + " fark: " + diffs.subList(0, Math.min(5, diffs.size())));
            // tekil yol toplu yolla aynı
            assertEquals(scores[7], model.score(batch[7]), 1e-6f);
        }
    }

    @Test
    void invalidModelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> OnnxModel.load("bu bir model değil".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void requestAppendsBodyAsQuery() {
        assertEquals("/a?x=1", HttpFeatures.request("/a?x=1", null));
        assertEquals("/a?x=1", HttpFeatures.request("/a?x=1", "-"));
        assertEquals("/login?u=a&p=b", HttpFeatures.request("/login", "u=a&p=b"));
        assertEquals("/a?x=1&u=a", HttpFeatures.request("/a?x=1", "u=a"));
    }
}
