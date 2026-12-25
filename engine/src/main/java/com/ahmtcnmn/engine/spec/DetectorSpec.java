package com.ahmtcnmn.engine.spec;

import java.util.List;

/**
 * rules/detectors/*.yaml ya da rules/virtual-patches/*.yaml dosyasının doğrulanmış hali.
 * parsers: hangi parser'ların ürettiği satırlara uygulanır.
 * conditions: hepsi aynı satırda sağlanmalı. YAML'daki kısa biçim (field + transforms + patterns) tek koşula çevrilir.
 * maxLength: her koşulda incelenen metnin en fazla uzunluğu (ReDoS'a karşı); fazlası kesilir.
 * action: eşleşme üzerine Manager'ın ne yapacağı (zorunlu). meta: kuralın kökeni (detector'da isteğe bağlı, null olabilir).
 * virtualPatch: dosya virtual-patches/ altında; o zaman appliesTo ve meta zorunlu.
 * appliesTo: kuralın hedeflediği yazılımlar, biri envanterde varsa kural çalışır (boş liste = her yerde çalışır).
 * model: verildiyse kural desen yerine ML modelinin skoruna bakar (Madde 11; conditions boş olur).
 * bucket: verildiyse eşleşmeler IP başına leaky bucket'ta sayılır, yalnız taşınca olay üretilir (Madde 5a; null = her eşleşme olay).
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
        MetaSpec meta,
        boolean virtualPatch,
        List<AppliesToSpec> appliesTo,
        BucketSpec bucket,
        ModelSpec model) {
}
