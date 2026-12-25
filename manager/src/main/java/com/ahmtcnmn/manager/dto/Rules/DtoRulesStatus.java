package com.ahmtcnmn.manager.dto.Rules;

import java.time.Instant;
import java.util.List;

import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.AppliesToSpec;
import com.ahmtcnmn.engine.spec.BucketSpec;
import com.ahmtcnmn.engine.spec.ConditionSpec;
import com.ahmtcnmn.engine.spec.MetaSpec;
import com.ahmtcnmn.engine.spec.ModelSpec;

/** Panel: dağıtılan kural seti, son yükleme hatası ve Agent'ların senkron durumu. */
public record DtoRulesStatus(
    String version,
    Instant loadedAt,
    String rulesDir,
    String lastError,
    Instant lastErrorAt,
    List<Parser> parsers,
    List<Detector> detectors,
    long agentsTotal,
    long agentsInSync
) {
    public record Parser(String name, String description, String file) {}

    /**
     * conditions: hepsi sağlanmalı (kısa biçimli kurallarda tek koşul). meta yoksa null.
     * virtualPatch: virtual-patches/ altındaki kural; appliesTo hedeflediği yazılımlar (detector'larda genelde boş).
     * bucket: leaky bucket (Madde 5a; yoksa null). model: ML kuralı (Madde 11; yoksa null).
     */
    public record Detector(String name, String description, String eventType, int severity, List<String> parsers,
                           List<ConditionSpec> conditions, int maxLength, ActionSpec action, MetaSpec meta,
                           boolean virtualPatch, List<AppliesToSpec> appliesTo, String file,
                           BucketSpec bucket, ModelSpec model) {}
}
