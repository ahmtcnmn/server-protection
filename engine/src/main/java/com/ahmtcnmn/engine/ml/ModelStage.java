package com.ahmtcnmn.engine.ml;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.spec.ModelSpec;

/**
 * ML kurallarının aşaması (Madde 11): model kuralı (rules/detectors/*.yaml içinde model:) satırın parser'ına uyuyorsa
 * isteğin feature'ları (HttpFeatures, gövde sorguya eklenir) modelden geçer; skor eşiğin altındaysa tespit döner
 * (pattern "model", matched "skor -0.1532 < -0.1196"). Tespit ardından BucketStage'e girer: tek anormal istek değil,
 * kısa sürede birkaç anormal istek olay olur.
 *
 * Agent canlıda ve Replay aynı sınıfı kullanır. Modeller ilk kullanımda yüklenir ve kural seti değişince (sürüm)
 * yenilenir. Yükleme hatası (bozuk model, yerel kütüphane yok) Agent'ı düşürmez: o kural atlanır, hata lastError'da.
 * Thread-safe. onnxruntime gerektirir (engine'de isteğe bağlı; Manager bu sınıfı kullanmaz).
 */
public final class ModelStage implements AutoCloseable {

    public static final String PATTERN = "model";

    /** Yüklü model ve (v2'de) site profili. */
    private record Entry(OnnxModel model, SiteProfile profile) {}

    private final Map<String, Entry> loaded = new HashMap<>();
    private String loadedVersion;
    private volatile String lastError;

    public List<Detection> apply(RuleSet rules, ParsedLine line) {
        List<Detection> out = null;
        for (CompiledDetector d : rules.detectors()) {
            ModelSpec spec = d.spec().model();
            if (spec == null || !d.appliesTo(line.parser()) || !d.passes(line)) continue;
            Optional<Entry> entry = model(rules, spec.name());
            if (entry.isEmpty()) continue;
            String url = line.field("url");
            if (url == null) continue;
            String body = line.field("body");
            float score = entry.get().model().score(HttpFeatures.of(line.field("method"), HttpFeatures.request(url, body)));
            String matched = null;
            SiteProfile profile = entry.get().profile();
            if (profile != null) {
                // v2: birleşik skor (z-skorlarının en büyüğü) > eşik; hangi sinyalin belirlediği de yazılır
                SiteProfile.Score c = profile.combined(profile.signals(url, body, score));
                if (c.value() > spec.threshold()) {
                    matched = String.format(Locale.ROOT, "skor %.2f > %.2f (%s)", c.value(), spec.threshold(), c.signal());
                }
            } else if (score < spec.threshold()) {
                matched = String.format(Locale.ROOT, "skor %.4f < %.4f", score, spec.threshold());
            }
            if (matched != null) {
                if (out == null) out = new ArrayList<>(1);
                out.add(new Detection(d.name(), d.spec().eventType(), d.spec().severity(), "url", PATTERN, matched));
            }
        }
        return out == null ? List.of() : out;
    }

    private synchronized Optional<Entry> model(RuleSet rules, String name) {
        if (!rules.version().equals(loadedVersion)) {
            closeAll();
            loadedVersion = rules.version();
        }
        Entry m = loaded.get(name);
        if (m != null) return Optional.of(m);
        if (loaded.containsKey(name)) return Optional.empty(); // daha önce yüklenemedi
        OnnxModel model = null;
        try {
            model = OnnxModel.load(rules.model(name).orElseThrow(() -> new IllegalArgumentException("kural setinde yok")));
            SiteProfile profile = rules.profile(name).map(SiteProfile::parse).orElse(null);
            m = new Entry(model, profile);
            loaded.put(name, m);
            lastError = null;
            return Optional.of(m);
        } catch (RuntimeException | LinkageError e) {
            if (model != null) model.close();
            loaded.put(name, null);
            lastError = "model '" + name + "' yüklenemedi: " + e.getMessage();
            return Optional.empty();
        }
    }

    /** Son model yükleme hatası (yoksa null); Agent log'a yazar. */
    public String lastError() {
        return lastError;
    }

    private void closeAll() {
        loaded.values().forEach(m -> {
            if (m != null) m.model().close();
        });
        loaded.clear();
    }

    @Override
    public synchronized void close() {
        closeAll();
    }
}
