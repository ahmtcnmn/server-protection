package com.ahmtcnmn.engine.ml;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Site profili ve birleşik skor (Madde 11, feature zenginleştirme v2). Python karşılığı: ml/profile.py — İKİSİ BİREBİR
 * AYNI OLMALI; SiteProfileTest Python'un ürettiği altın dosyayla (golden-combined.tsv) karşılaştırır.
 *
 * Profil yalnız normal trafikten öğrenilir: karakter 3-gram sıklıkları ve şablonlanmış yol + parametre adı başına değer
 * uzunluğu ortalaması/varyansı. Dört sinyal (büyük = anormal): iforest (-IF skoru), ngram_mean (-ortalama log-olasılık),
 * ngram_unseen (görülmemiş 3-gram oranı), length (Chebyshev uzunluk sapması). Birleşik skor = z-skorlarının en büyüğü.
 * Yol şablonlama: sayı, 8+ hex, uuid ve 20+ karakterlik token parçaları {x} olur.
 * Değişmez ve thread-safe.
 */
public final class SiteProfile {

    public static final int VERSION = 1;
    public static final List<String> SIGNALS = List.of("iforest", "ngram_mean", "ngram_unseen", "length");
    private static final Pattern SEG = Pattern.compile("^(\\d+|[0-9a-fA-F]{8,}|[0-9a-fA-F-]{36}|[A-Za-z0-9_-]{20,})$");

    /** Birleşik skor ve onu belirleyen sinyal. */
    public record Score(double value, String signal) {}

    private final double denom;
    private final Map<Integer, Integer> trigrams;
    private final Map<String, double[]> lengths;
    private final double[][] z;
    private final double threshold;

    private SiteProfile(double denom, Map<Integer, Integer> trigrams, Map<String, double[]> lengths, double[][] z, double threshold) {
        this.denom = denom;
        this.trigrams = trigrams;
        this.lengths = lengths;
        this.z = z;
        this.threshold = threshold;
    }

    /** train.py / make_golden.py'nin yazdığı JSON; biçim bozuksa IllegalArgumentException. */
    @SuppressWarnings("unchecked")
    public static SiteProfile parse(byte[] json) {
        try {
            LoaderOptions opts = new LoaderOptions();
            opts.setCodePointLimit(16 * 1024 * 1024);
            opts.setMaxAliasesForCollections(0);
            Map<String, Object> m = (Map<String, Object>) new Yaml(new SafeConstructor(opts))
                    .load(new String(json, StandardCharsets.UTF_8));
            if (((Number) m.get("version")).intValue() != VERSION) {
                throw new IllegalArgumentException("profil sürümü " + m.get("version") + " desteklenmiyor (beklenen " + VERSION + ")");
            }
            if (!SIGNALS.equals(m.get("signals"))) {
                throw new IllegalArgumentException("profil sinyalleri farklı: " + m.get("signals"));
            }
            Map<Integer, Integer> tri = new HashMap<>();
            for (Map.Entry<String, Object> e : ((Map<String, Object>) m.get("trigrams")).entrySet()) {
                tri.put(Integer.parseInt(e.getKey(), 16), ((Number) e.getValue()).intValue());
            }
            Map<String, double[]> len = new HashMap<>();
            for (Map.Entry<String, Object> e : ((Map<String, Object>) m.get("lengths")).entrySet()) {
                List<Number> v = (List<Number>) e.getValue();
                len.put(e.getKey(), new double[] {v.get(0).doubleValue(), v.get(1).doubleValue()});
            }
            Map<String, Object> zm = (Map<String, Object>) m.get("z");
            double[][] z = new double[SIGNALS.size()][];
            for (int i = 0; i < SIGNALS.size(); i++) {
                List<Number> v = (List<Number>) zm.get(SIGNALS.get(i));
                z[i] = new double[] {v.get(0).doubleValue(), v.get(1).doubleValue()};
            }
            double denom = ((Number) m.get("total")).doubleValue() + ((Number) m.get("vocab")).doubleValue();
            return new SiteProfile(denom, tri, len, z, ((Number) m.get("threshold")).doubleValue());
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("site profili okunamadı: " + e.getMessage(), e);
        }
    }

    /** Eğitimde seçilen eşik (birleşik skorun p99,9'u). Kuralın eşiği bundan farklı yazılabilir. */
    public double threshold() {
        return threshold;
    }

    /** Dört sinyal; ifScore ONNX 'scores' (sklearn decision_function). */
    public double[] signals(String url, String body, float ifScore) {
        String r = HttpFeatures.request(url, body);
        byte[] raw = r.getBytes(StandardCharsets.UTF_8);
        byte[] d = HttpFeatures.decode(raw);
        double ngMean = 0, ngUnseen = 0;
        if (d.length >= 3) {
            double sum = 0;
            int unseen = 0, n = d.length - 2;
            for (int i = 0; i < n; i++) {
                int key = (d[i] & 0xFF) << 16 | (d[i + 1] & 0xFF) << 8 | (d[i + 2] & 0xFF);
                int c = trigrams.getOrDefault(key, 0);
                if (c == 0) unseen++;
                sum += Math.log((c + 1) / denom);
            }
            ngMean = -sum / n;
            ngUnseen = (double) unseen / n;
        }
        double length = 0;
        int q = indexOf(raw, (byte) '?');
        byte[] pathRaw = q < 0 ? raw : slice(raw, 0, q);
        String path = template(new String(HttpFeatures.decode(pathRaw), StandardCharsets.ISO_8859_1));
        if (q >= 0) {
            int start = q + 1;
            for (int i = start; i <= raw.length; i++) {
                if (i == raw.length || raw[i] == '&') {
                    if (i > start) {
                        int eq = -1;
                        for (int j = start; j < i; j++) {
                            if (raw[j] == '=') {
                                eq = j;
                                break;
                            }
                        }
                        String k = new String(HttpFeatures.decode(slice(raw, start, eq < 0 ? i : eq)), StandardCharsets.ISO_8859_1);
                        int vlen = eq < 0 ? 0 : HttpFeatures.decode(slice(raw, eq + 1, i)).length;
                        double[] st = lengths.get(path + "\t" + k);
                        if (st != null) {
                            double dev = (vlen - st[0]) * (vlen - st[0]);
                            double prob = dev == 0 ? 1.0 : Math.min(1.0, st[1] / dev);
                            length = Math.max(length, -Math.log(Math.max(prob, 1e-9)));
                        }
                    }
                    start = i + 1;
                }
            }
        }
        return new double[] {-(double) ifScore, ngMean, ngUnseen, length};
    }

    public Score combined(double[] sig) {
        double best = Double.NEGATIVE_INFINITY;
        String name = "";
        for (int i = 0; i < sig.length; i++) {
            double v = (sig[i] - z[i][0]) / z[i][1];
            if (v > best) {
                best = v;
                name = SIGNALS.get(i);
            }
        }
        return new Score(best, name);
    }

    static String template(String path) {
        String[] parts = path.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(SEG.matcher(parts[i]).matches() ? "{x}" : parts[i]);
        }
        return sb.toString();
    }

    private static int indexOf(byte[] a, byte b) {
        for (int i = 0; i < a.length; i++) if (a[i] == b) return i;
        return -1;
    }

    private static byte[] slice(byte[] a, int from, int to) {
        byte[] r = new byte[to - from];
        System.arraycopy(a, from, r, 0, r.length);
        return r;
    }
}
