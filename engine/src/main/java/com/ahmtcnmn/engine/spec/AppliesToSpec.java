package com.ahmtcnmn.engine.spec;

import java.util.List;

/**
 * Sanal yamanın hedeflediği yazılım (Madde 17): ecosystem + name ile tanınan paketin versionRange'e uyan sürümü.
 * Agent kendi envanterinde böyle bir yazılım yoksa kuralı çalıştırmaz (envanter 17.2'de; sürüm karşılaştırma 17.1'de).
 * versionRange YAML'daki metin (ör. "&gt;= 1.0, &lt; 1.4.2"); constraints onun ayrıştırılmış hali, hepsi sağlanmalı.
 */
public record AppliesToSpec(Ecosystem ecosystem, String name, String versionRange, List<VersionConstraint> constraints) {

    public enum Ecosystem {
        /** Ubuntu deb paketi (dpkg sürüm sıralaması). */
        UBUNTU("ubuntu"),
        DEBIAN("debian"),
        /** WordPress çekirdeği; name "wordpress". */
        WORDPRESS("wordpress"),
        WORDPRESS_PLUGIN("wordpress-plugin"),
        WORDPRESS_THEME("wordpress-theme"),
        NPM("npm"),
        PYPI("pypi"),
        PACKAGIST("packagist");

        private final String yamlName;

        Ecosystem(String yamlName) {
            this.yamlName = yamlName;
        }

        public String yamlName() {
            return yamlName;
        }
    }

    /** Tek karşılaştırma, ör. "&lt; 2.19.26". */
    public record VersionConstraint(Op op, String version) {}

    public enum Op {
        LT("<"),
        LE("<="),
        GT(">"),
        GE(">="),
        EQ("=");

        private final String symbol;

        Op(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }
    }
}
