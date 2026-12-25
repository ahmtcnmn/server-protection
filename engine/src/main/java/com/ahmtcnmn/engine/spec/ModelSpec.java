package com.ahmtcnmn.engine.spec;

/**
 * ML kuralı (Madde 11): patterns yerine rules/models/&lt;name&gt;.onnx modelinin skoruna bakılır. Skor sklearn
 * decision_function ile aynıdır (negatif = anormal); skor threshold'un altındaysa eşleşme sayılır. Model bir kural
 * değil yalnız sinyaldir: kuralın bucket'ı (aynı IP'den kısa sürede birkaç anomali) ve action'ı (önce simulate) uygulanır.
 */
public record ModelSpec(String name, double threshold) {
}
