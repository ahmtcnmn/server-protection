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

    private final Map<String, OnnxModel> loaded = new HashMap<>();
    private String loadedVersion;
    private volatile String lastError;

    public List<Detection> apply(RuleSet rules, ParsedLine line) {
        List<Detection> out = null;
        for (CompiledDetector d : rules.detectors()) {
            ModelSpec spec = d.spec().model();
            if (spec == null || !d.appliesTo(line.parser())) continue;
            Optional<OnnxModel> model = model(rules, spec.name());
            if (model.isEmpty()) continue;
            String url = line.field("url");
            if (url == null) continue;
            float score = model.get().score(HttpFeatures.of(line.field("method"), HttpFeatures.request(url, line.field("body"))));
            if (score < spec.threshold()) {
                if (out == null) out = new ArrayList<>(1);
                out.add(new Detection(d.name(), d.spec().eventType(), d.spec().severity(), "url", PATTERN,
                        String.format(Locale.ROOT, "skor %.4f < %.4f", score, spec.threshold())));
            }
        }
        return out == null ? List.of() : out;
    }

    private synchronized Optional<OnnxModel> model(RuleSet rules, String name) {
        if (!rules.version().equals(loadedVersion)) {
            closeAll();
            loadedVersion = rules.version();
        }
        OnnxModel m = loaded.get(name);
        if (m != null) return Optional.of(m);
        if (loaded.containsKey(name)) return Optional.empty(); // daha önce yüklenemedi
        try {
            m = OnnxModel.load(rules.model(name).orElseThrow(() -> new IllegalArgumentException("kural setinde yok")));
            loaded.put(name, m);
            lastError = null;
            return Optional.of(m);
        } catch (RuntimeException | LinkageError e) {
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
            if (m != null) m.close();
        });
        loaded.clear();
    }

    @Override
    public synchronized void close() {
        closeAll();
    }
}
