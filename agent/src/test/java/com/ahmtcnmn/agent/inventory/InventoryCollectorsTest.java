package com.ahmtcnmn.agent.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ahmtcnmn.agent.service.SensitiveDataMasker;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

import tools.jackson.databind.json.JsonMapper;

class InventoryCollectorsTest {

    @TempDir
    Path tmp;

    @Test
    void dpkgKeepsInstalledPackagesWithSourceName() {
        String out = """
                libssl3t64:amd64\t3.0.13-0ubuntu3.4\topenssl\t3.0.13-0ubuntu3.4\tii\s
                nginx\t1.24.0-2ubuntu7.1\tnginx\t1.24.0-2ubuntu7.1\tii\s
                oldpkg\t1.0\t\t\trc\s
                zlib1g:amd64\t1:1.3.dfsg-3.1ubuntu2+b1\tzlib\t1:1.3.dfsg-3.1ubuntu2\tii\s
                """;
        List<InventoryItem> items = DpkgCollector.parse(out, Ecosystem.UBUNTU);
        assertEquals(3, items.size());
        assertEquals(new InventoryItem(Ecosystem.UBUNTU, "libssl3t64", "openssl", "3.0.13-0ubuntu3.4", null, false), items.get(0));
        // binNMU (+b1): açık kayıtları kaynak sürümle karşılaştırılır
        assertEquals("1:1.3.dfsg-3.1ubuntu2", items.get(2).version());
        assertEquals("zlib", items.get(2).sourceName());
    }

    @Test
    void wordpressCoreAndPluginsAndThemes() throws Exception {
        Path site = tmp.resolve("site/public");
        write(site.resolve("wp-includes/version.php"), "<?php\n$wp_version = '6.4.2';\n");
        write(site.resolve("wp-content/plugins/contact-form-x/contact-form-x.php"),
                "<?php\n/**\n * Plugin Name: Contact Form X\n * Version: 1.4.1\n */\n");
        write(site.resolve("wp-content/plugins/contact-form-x/includes/other.php"), "<?php // Version: 9.9");
        write(site.resolve("wp-content/plugins/readme-only/readme.txt"), "=== X ===\nStable tag: 2.0.3\n");
        write(site.resolve("wp-content/plugins/hello.php"), "<?php\n/*\nPlugin Name: Hello Dolly\nVersion: 1.7.2\n*/");
        write(site.resolve("wp-content/plugins/index.php"), "<?php // Silence is golden.");
        write(site.resolve("wp-content/themes/twentytwentyfour/style.css"), "/*\nTheme Name: Twenty Twenty-Four\nVersion: 1.0\n*/");

        List<InventoryItem> items = new WordPressCollector(List.of(tmp.toString())).collect(null);
        String path = site.toAbsolutePath().normalize().toString();
        assertEquals(List.of(
                new InventoryItem(Ecosystem.WORDPRESS, "wordpress", null, "6.4.2", path, true),
                new InventoryItem(Ecosystem.WORDPRESS_PLUGIN, "contact-form-x", null, "1.4.1", path, true),
                new InventoryItem(Ecosystem.WORDPRESS_PLUGIN, "hello", null, "1.7.2", path, true),
                new InventoryItem(Ecosystem.WORDPRESS_PLUGIN, "readme-only", null, "2.0.3", path, true),
                new InventoryItem(Ecosystem.WORDPRESS_THEME, "twentytwentyfour", null, "1.0", path, true)), items);
    }

    @Test
    void lockfiles() throws Exception {
        write(tmp.resolve("app/composer.lock"), """
                {"packages":[{"name":"guzzlehttp/guzzle","version":"7.4.0"}],"packages-dev":[{"name":"phpunit/phpunit","version":"v9.5.0"}]}""");
        write(tmp.resolve("app/package-lock.json"), """
                {"lockfileVersion":3,"packages":{"":{"name":"app"},"node_modules/lodash":{"version":"4.17.20"},
                 "node_modules/a/node_modules/@scope/b":{"version":"1.0.0"}}}""");
        write(tmp.resolve("app/requirements.txt"), "Django==4.2.1\n# yorum\nrequests>=2.0\nuvicorn[standard]==0.23.2\n");
        write(tmp.resolve("app/poetry.lock"), "[[package]]\nname = \"jinja2\"\nversion = \"3.1.2\"\n\n[[package]]\nname = \"flask\"\nversion = \"2.0.0\"\n");
        write(tmp.resolve("app/node_modules/x/package-lock.json"), "{\"packages\":{\"node_modules/evil\":{\"version\":\"1\"}}}");

        List<InventoryItem> items = new LockfileCollector(List.of(tmp.toString()), JsonMapper.builder().build()).collect(null);
        List<String> found = new ArrayList<>();
        items.forEach(i -> found.add(i.ecosystem().yamlName() + " " + i.name() + " " + i.version()));
        found.sort(null);
        assertEquals(List.of(
                "npm @scope/b 1.0.0", "npm lodash 4.17.20",
                "packagist guzzlehttp/guzzle 7.4.0", "packagist phpunit/phpunit 9.5.0",
                "pypi Django 4.2.1", "pypi flask 2.0.0", "pypi jinja2 3.1.2", "pypi uvicorn 0.23.2"), found);
        assertTrue(items.stream().allMatch(InventoryItem::exposed));
    }

    @Test
    void loopbackListenersAreNotExposed() {
        assertTrue(ExposureScanner.isLoopback("127.0.0.1:631"));
        assertTrue(ExposureScanner.isLoopback("[::1]:5432"));
        assertEquals(false, ExposureScanner.isLoopback("0.0.0.0:80"));
        assertEquals(false, ExposureScanner.isLoopback("[::]:443"));
        assertEquals(false, ExposureScanner.isLoopback("*:22"));
    }

    @Test
    void masksSensitiveValues() {
        SensitiveDataMasker m = new SensitiveDataMasker(List.of("password", "pass", "token", "card"));
        assertEquals("user=ali&password=***&remember=1", m.mask("user=ali&password=hunter2&remember=1"));
        assertEquals("/reset?token=***", m.mask("/reset?token=abc123"));
        assertEquals("{\\\"user\\\":\\\"a\\\",\\\"new_password\\\":\\\"***\\\"}", m.mask("{\\\"user\\\":\\\"a\\\",\\\"new_password\\\":\\\"s3cret\\\"}"));
        assertEquals("{\"card_number\": \"***\"}", m.mask("{\"card_number\": \"4111111111111111\"}"));
        assertEquals("id=1' OR 1=1--", m.mask("id=1' OR 1=1--"));
        assertEquals(null, m.mask(null));
    }

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
