package com.ahmtcnmn.engine.ml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Python↔Java feature aynılığı (Madde 11, yol haritasının "en kritik noktası"): ml/make_golden.py'nin ml/features.py ile
 * ürettiği altın dosyadaki her satır için HttpFeatures aynı sayıları üretmeli. Fark varsa model Java'da eğitildiği
 * veriden farklı girdi görür ve skorlar sessizce bozulur.
 */
class HttpFeaturesTest {

    @Test
    void matchesPythonGoldenFile() throws Exception {
        InputStream in = getClass().getResourceAsStream("/ml/golden-features.tsv");
        assertNotNull(in, "altın dosya yok: ml/make_golden.py ile üretin");
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) lines.add(l);
        }
        assertTrue(lines.get(0).contains("feature_version=" + HttpFeatures.VERSION), "altın dosya başka feature sürümüyle üretilmiş");
        String[] header = lines.get(1).split("\t", -1);
        assertEquals(HttpFeatures.NAMES, List.of(header).subList(2, header.length), "feature adları/sırası Python ile aynı olmalı");

        int checked = 0;
        List<String> diffs = new ArrayList<>();
        for (String line : lines.subList(2, lines.size())) {
            String[] c = line.split("\t", -1);
            float[] f = HttpFeatures.of(c[0], c[1]);
            assertEquals(HttpFeatures.SIZE, f.length);
            for (int i = 0; i < HttpFeatures.SIZE; i++) {
                float expected = Float.parseFloat(c[i + 2]);
                if (Math.abs(f[i] - expected) > 1e-5f * Math.max(1f, Math.abs(expected))) {
                    diffs.add(c[0] + " " + c[1] + " → " + HttpFeatures.NAMES.get(i) + ": java " + f[i] + ", python " + expected);
                }
            }
            checked++;
        }
        assertTrue(checked >= 200, "en az 200 satır: " + checked);
        assertTrue(diffs.isEmpty(), diffs.size() + " fark:\n" + String.join("\n", diffs.subList(0, Math.min(10, diffs.size()))));
    }

    @Test
    void basicValuesAreAsDocumented() {
        float[] f = HttpFeatures.of("GET", "/a/b.php?id=1%27%20or%201=1&x=");
        assertEquals("/a/b.php?id=1' or 1=1&x=".length(), (int) f[0]); // url_len (çözülmüş)
        assertEquals(2, (int) f[3]);   // param_count
        assertEquals(9, (int) f[4]);   // max_param_len: "1' or 1=1"
        assertEquals(2, (int) f[5]);   // path_depth
        assertEquals(1, (int) f[10]);  // quote_count
        assertEquals(3, (int) f[13]);  // pct_raw_count
        assertEquals(0, (int) f[18]);  // GET
        assertEquals(2, (int) f[19]);  // .php → betik
    }
}
