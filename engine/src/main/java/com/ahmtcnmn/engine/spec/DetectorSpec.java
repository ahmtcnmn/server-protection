package com.ahmtcnmn.engine.spec;

import java.util.List;

/**
 * rules/detectors/*.yaml dosyasının doğrulanmış hali.
 * parsers: hangi parser'ların ürettiği satırlara uygulanır.
 * conditions: hepsi aynı satırda sağlanmalı. YAML'daki kısa biçim (field + transforms + patterns) tek koşula çevrilir.
 * maxLength: her koşulda incelenen metnin en fazla uzunluğu (ReDoS'a karşı); fazlası kesilir.
 * action: eşleşme üzerine Manager'ın ne yapacağı (zorunlu). meta: kuralın kökeni (isteğe bağlı, null olabilir).
 */
public record DetectorSpec(
        String name,
        String description,
        String eventType,
        int severity,
        List<String> parsers,
        List<ConditionSpec> conditions,
        int maxLength,
        ActionSpec action,
        MetaSpec meta) {
}
