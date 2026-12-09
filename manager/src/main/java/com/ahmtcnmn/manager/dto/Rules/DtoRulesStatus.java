package com.ahmtcnmn.manager.dto.Rules;

import java.time.Instant;
import java.util.List;

import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.ConditionSpec;
import com.ahmtcnmn.engine.spec.MetaSpec;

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

    /** conditions: hepsi sağlanmalı (kısa biçimli kurallarda tek koşul). meta yoksa null. */
    public record Detector(String name, String description, String eventType, int severity, List<String> parsers,
                           List<ConditionSpec> conditions, int maxLength, ActionSpec action, MetaSpec meta, String file) {}
}
