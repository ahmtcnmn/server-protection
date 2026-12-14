package com.ahmtcnmn.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Op;
import com.ahmtcnmn.engine.spec.AppliesToSpec.VersionConstraint;
import com.ahmtcnmn.engine.version.DpkgVersion;
import com.ahmtcnmn.engine.version.LooseVersion;
import com.ahmtcnmn.engine.version.Pep440Version;
import com.ahmtcnmn.engine.version.VersionComparator;

class VersionTest {

    /** Her çift için a &lt; b beklenir; ters sırada &gt;, kendisiyle 0. */
    private static void ascending(VersionComparator c, String... versions) {
        for (int i = 0; i + 1 < versions.length; i++) {
            String a = versions[i], b = versions[i + 1];
            assertTrue(c.compare(a, b) < 0, a + " < " + b + " olmalı");
            assertTrue(c.compare(b, a) > 0, b + " > " + a + " olmalı");
            assertEquals(0, c.compare(a, a), a + " = " + a + " olmalı");
        }
    }

    @Test
    void dpkgOrder() {
        // dpkg'nin kendi örnekleri (deb-version(7)) ve Ubuntu/Debian güvenlik güncellemesi sürümleri
        ascending(DpkgVersion.COMPARATOR, "1.0~~", "1.0~~a", "1.0~", "1.0", "1.0a", "1.0+", "1.0.1");
        ascending(DpkgVersion.COMPARATOR, "1.0~rc1", "1.0", "1.0-1", "1.0-1ubuntu1", "1.0-2");
        ascending(DpkgVersion.COMPARATOR, "2.36-9", "2.36-9+deb12u3", "2.36-9+deb12u4", "2.36-9+deb12u10");
        ascending(DpkgVersion.COMPARATOR, "1.1.1f-1ubuntu2.3", "1.1.1f-1ubuntu2.20", "3.0.13-0ubuntu3.4", "3.0.13-0ubuntu3.5");
        ascending(DpkgVersion.COMPARATOR, "9.9", "1:0.1", "2:0.1");
        assertEquals(0, DpkgVersion.compare("1.0", "1.0-0"));
        assertEquals(0, DpkgVersion.compare("0:1.0", "1.0"));
        assertEquals(0, DpkgVersion.compare("1.01", "1.1"));
        // revizyon yalnız son tireden ayrılır
        ascending(DpkgVersion.COMPARATOR, "1.2-3-1", "1.2-3-2");
    }

    @Test
    void looseOrder() {
        ascending(LooseVersion.COMPARATOR, "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0");
        ascending(LooseVersion.COMPARATOR, "6.5-RC1", "6.5", "6.5.1", "6.10");
        ascending(LooseVersion.COMPARATOR, "2.19.25", "2.19.26", "2.20");
        ascending(LooseVersion.COMPARATOR, "1.0rc2", "1.0rc10", "1.0");
        assertEquals(0, LooseVersion.compare("5.9", "5.9.0"));
        assertEquals(0, LooseVersion.compare("v2.1.0", "2.1.0"));
        assertEquals(0, LooseVersion.compare("1.0.0+build.5", "1.0.0"));
    }

    @Test
    void pep440Order() {
        ascending(Pep440Version.COMPARATOR, "1.0.dev1", "1.0a1", "1.0b2", "1.0rc1", "1.0rc10", "1.0", "1.0.post1", "1.0.1");
        ascending(Pep440Version.COMPARATOR, "1.0.post1.dev1", "1.0.post1");
        ascending(Pep440Version.COMPARATOR, "2.0", "1!0.5");
        assertEquals(0, Pep440Version.compare("2.0", "2.0.0"));
        assertEquals(0, Pep440Version.compare("1.0-1", "1.0.post1"));
        assertEquals(0, Pep440Version.compare("1.0.0RC1", "1.0.0rc1"));
    }

    private static AppliesToSpec range(Ecosystem e, String name, String text, VersionConstraint... cs) {
        return new AppliesToSpec(e, name, text, List.of(cs));
    }

    @Test
    void rangeContains() {
        AppliesToSpec r = range(Ecosystem.WORDPRESS_PLUGIN, "contact-form-x", ">= 1.0, < 1.4.2",
                new VersionConstraint(Op.GE, "1.0"), new VersionConstraint(Op.LT, "1.4.2"));
        assertTrue(r.contains("1.0"));
        assertTrue(r.contains("1.4.1"));
        assertTrue(r.contains("1.4.2-beta"));
        assertFalse(r.contains("1.4.2"));
        assertFalse(r.contains("0.9.9"));
        AppliesToSpec deb = range(Ecosystem.DEBIAN, "glibc", "< 2.36-9+deb12u4", new VersionConstraint(Op.LT, "2.36-9+deb12u4"));
        assertTrue(deb.contains("2.36-9+deb12u3"));
        assertFalse(deb.contains("2.36-9+deb12u10"));
        AppliesToSpec eq = range(Ecosystem.NPM, "lodash", "= 4.17.20", new VersionConstraint(Op.EQ, "4.17.20"));
        assertTrue(eq.contains("4.17.20"));
        assertFalse(eq.contains("4.17.21"));
    }

    @Test
    void matchesInventoryItem() {
        AppliesToSpec openssl = range(Ecosystem.UBUNTU, "openssl", "< 3.0.13-0ubuntu3.5", new VersionConstraint(Op.LT, "3.0.13-0ubuntu3.5"));
        // Ubuntu açıkları kaynak paket adıyla kayıtlı: ikili paket libssl3, kaynak paket openssl
        InventoryItem libssl = new InventoryItem(Ecosystem.UBUNTU, "libssl3t64", "openssl", "3.0.13-0ubuntu3.4", null, false);
        assertTrue(openssl.matches(libssl));
        assertFalse(openssl.matches(new InventoryItem(Ecosystem.UBUNTU, "libssl3t64", "openssl", "3.0.13-0ubuntu3.5", null, false)));
        assertFalse(openssl.matches(new InventoryItem(Ecosystem.DEBIAN, "openssl", "openssl", "3.0.0", null, false)));

        AppliesToSpec py = range(Ecosystem.PYPI, "Django_Rest.Framework", "< 3.15", new VersionConstraint(Op.LT, "3.15"));
        assertFalse(py.matches(new InventoryItem(Ecosystem.PYPI, "djangorestframework", null, "3.14", null, false)));
        assertTrue(py.matches(new InventoryItem(Ecosystem.PYPI, "django-rest-framework", null, "3.14", null, false)));
        assertTrue(py.firstMatch(List.of(libssl, new InventoryItem(Ecosystem.PYPI, "django-rest-framework", null, "3.14.0", null, true))).isPresent());
    }

    @Test
    void inventoryHashIgnoresOrderAndDuplicates() {
        InventoryItem a = new InventoryItem(Ecosystem.UBUNTU, "nginx", "nginx", "1.24.0-2ubuntu7", null, true);
        InventoryItem b = new InventoryItem(Ecosystem.WORDPRESS, "wordpress", null, "6.4.2", "/var/www/html", true);
        Inventory.OsInfo os = new Inventory.OsInfo("ubuntu", "24.04", "noble", "Ubuntu 24.04 LTS");
        Inventory x = Inventory.of(os, List.of(a, b));
        Inventory y = Inventory.of(os, List.of(b, a, b));
        assertEquals(x.hash(), y.hash());
        assertEquals(x.items(), y.items());
        assertEquals(64, x.hash().length());
        assertFalse(x.hash().equals(Inventory.of(os, List.of(a, b.withExposed(false))).hash()));
    }
}
