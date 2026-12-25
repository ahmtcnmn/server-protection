package com.ahmtcnmn.engine.spec;

import java.time.Duration;

/**
 * Detector'ın eşleşmesi üzerine ne yapılacağı (Manager uygular; Agent yalnız event gönderir).
 * mode: BLOCK → aynı IP'den window içinde threshold kadar eşleşme olunca karar üretilir;
 * MONITOR → event kaydedilir, karar üretilmez (yeni ve zayıf kurallar için);
 * SIMULATE → BLOCK gibi sayılır ve karar üretilir ama karar simüle işaretlenir: Agent'a gitmez, ufw değişmez
 * (Madde 8; yeni kuralı canlı trafikte "kimi banlardı" diye denemek için, sonra block'a alınır).
 */
public record ActionSpec(Mode mode, int threshold, Duration window) {

    public enum Mode {
        BLOCK("block"),
        MONITOR("monitor"),
        SIMULATE("simulate");

        private final String yamlName;

        Mode(String yamlName) {
            this.yamlName = yamlName;
        }

        public String yamlName() {
            return yamlName;
        }
    }
}
