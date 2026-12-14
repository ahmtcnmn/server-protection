package com.ahmtcnmn.engine.version;

import java.util.Comparator;

import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

/**
 * Ekosisteme göre sürüm sıralaması (Madde 17.1). Saf Java; aynı girdide her makinede aynı sonucu verir.
 * Debian/Ubuntu dpkg algoritmasını, PyPI PEP 440'ı, diğerleri (WordPress, npm, Packagist) gevşek semver'i kullanır.
 */
public interface VersionComparator extends Comparator<String> {

    static VersionComparator of(Ecosystem ecosystem) {
        return switch (ecosystem) {
            case UBUNTU, DEBIAN -> DpkgVersion.COMPARATOR;
            case PYPI -> Pep440Version.COMPARATOR;
            case WORDPRESS, WORDPRESS_PLUGIN, WORDPRESS_THEME, NPM, PACKAGIST -> LooseVersion.COMPARATOR;
        };
    }
}
