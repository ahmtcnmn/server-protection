package com.ahmtcnmn.engine.spec;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.version.VersionComparator;

/**
 * Sanal yamanın hedeflediği yazılım (Madde 17): ecosystem + name ile tanınan paketin versionRange'e uyan sürümü.
 * Agent kendi envanterinde böyle bir yazılım yoksa kuralı çalıştırmaz (envanter 17.2'de; sürüm karşılaştırma 17.1'de).
 * versionRange YAML'daki metin (ör. "&gt;= 1.0, &lt; 1.4.2"); constraints onun ayrıştırılmış hali, hepsi sağlanmalı.
 */
public record AppliesToSpec(Ecosystem ecosystem, String name, String versionRange, List<VersionConstraint> constraints) {

    /** Sürüm aralıktaki bütün karşılaştırmaları sağlıyor mu (ekosistemin sürüm sıralamasıyla). */
    public boolean contains(String version) {
        VersionComparator comparator = VersionComparator.of(ecosystem);
        for (VersionConstraint c : constraints) {
            int r = comparator.compare(version, c.version());
            boolean ok = switch (c.op()) {
                case LT -> r < 0;
                case LE -> r <= 0;
                case GT -> r > 0;
                case GE -> r >= 0;
                case EQ -> r == 0;
            };
            if (!ok) return false;
        }
        return true;
    }

    /** Öğe bu hedefe uyuyor mu: aynı ekosistem, aynı ad (Debian/Ubuntu'da kaynak paket adı da olur) ve aralıktaki sürüm. */
    public boolean matches(InventoryItem item) {
        if (item.ecosystem() != ecosystem) return false;
        boolean sameName = sameName(item.name()) || (item.sourceName() != null && sameName(item.sourceName()));
        return sameName && contains(item.version());
    }

    /** Envanterde bu hedefe uyan ilk öğe. */
    public Optional<InventoryItem> firstMatch(Collection<InventoryItem> inventory) {
        return inventory.stream().filter(this::matches).findFirst();
    }

    private boolean sameName(String other) {
        return normalize(ecosystem, other).equals(normalize(ecosystem, name));
    }

    /** Ekosistemin ad karşılaştırma kuralı: PyPI'da büyük/küçük harf ve -_. farkı yoktur (PEP 503); diğerlerinde harf duyarsız. */
    public static String normalize(Ecosystem ecosystem, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return ecosystem == Ecosystem.PYPI ? lower.replaceAll("[-_.]+", "-") : lower;
    }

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

        public static Optional<Ecosystem> fromYaml(String name) {
            for (Ecosystem e : values()) {
                if (e.yamlName.equals(name)) return Optional.of(e);
            }
            return Optional.empty();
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
