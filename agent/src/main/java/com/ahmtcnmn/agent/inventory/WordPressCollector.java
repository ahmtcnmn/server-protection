package com.ahmtcnmn.agent.inventory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

/**
 * Web köklerindeki (agent.inventory.web-roots) WordPress kurulumları: çekirdek (wp-includes/version.php),
 * eklentiler (wp-content/plugins/&lt;slug&gt;: ana dosya başlığındaki Version:, yoksa readme.txt Stable tag)
 * ve temalar (wp-content/themes/&lt;slug&gt;/style.css Version:). Web kökündeki her şey internete açık sayılır.
 * Kök klasörün kendisi ya da iki seviyeye kadar alt klasörleri (ör. /var/www/site1/public) aranır.
 */
@Component
public class WordPressCollector implements InventoryCollector {

    private static final Pattern WP_VERSION = Pattern.compile("\\$wp_version\\s*=\\s*'([^']+)'");
    private static final Pattern PLUGIN_NAME = Pattern.compile("(?im)^[ \\t/*#@]*Plugin Name\\s*:");
    private static final Pattern HEADER_VERSION = Pattern.compile("(?im)^[ \\t/*#@]*Version\\s*:\\s*(\\S+)");
    private static final Pattern STABLE_TAG = Pattern.compile("(?im)^\\s*Stable tag\\s*:\\s*(\\S+)");
    // WordPress dosya başlıklarını ilk 8 KB'tan okur; biz de öyle yapıyoruz
    private static final int HEADER_BYTES = 8192;
    private static final int SEARCH_DEPTH = 2;

    private final List<Path> webRoots;

    public WordPressCollector(@Value("${agent.inventory.web-roots:}") List<String> webRoots) {
        this.webRoots = webRoots.stream().map(String::trim).filter(s -> !s.isEmpty()).map(Path::of).toList();
    }

    @Override
    public String name() {
        return "wordpress";
    }

    @Override
    public boolean available(Inventory.OsInfo os) {
        return !webRoots.isEmpty();
    }

    @Override
    public List<InventoryItem> collect(Inventory.OsInfo os) throws IOException {
        List<InventoryItem> items = new ArrayList<>();
        for (Path root : webRoots) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> dirs = Files.walk(root, SEARCH_DEPTH)) {
                for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                    if (Files.isRegularFile(dir.resolve("wp-includes/version.php"))) {
                        collectSite(dir, items);
                    }
                }
            }
        }
        return items;
    }

    static void collectSite(Path site, List<InventoryItem> items) throws IOException {
        String path = site.toAbsolutePath().normalize().toString();
        Matcher core = WP_VERSION.matcher(Files.readString(site.resolve("wp-includes/version.php")));
        if (core.find()) {
            items.add(new InventoryItem(Ecosystem.WORDPRESS, "wordpress", null, core.group(1), path, true));
        }
        Path plugins = site.resolve("wp-content/plugins");
        if (Files.isDirectory(plugins)) {
            try (Stream<Path> entries = Files.list(plugins)) {
                for (Path p : entries.sorted().toList()) {
                    String version = Files.isDirectory(p) ? pluginVersion(p) : singleFilePluginVersion(p);
                    if (version != null) {
                        String slug = p.getFileName().toString().replaceFirst("\\.php$", "");
                        items.add(new InventoryItem(Ecosystem.WORDPRESS_PLUGIN, slug, null, version, path, true));
                    }
                }
            }
        }
        Path themes = site.resolve("wp-content/themes");
        if (Files.isDirectory(themes)) {
            try (Stream<Path> entries = Files.list(themes)) {
                for (Path t : entries.filter(Files::isDirectory).sorted().toList()) {
                    Path style = t.resolve("style.css");
                    String version = Files.isRegularFile(style) ? group(HEADER_VERSION, header(style)) : null;
                    if (version != null) {
                        items.add(new InventoryItem(Ecosystem.WORDPRESS_THEME, t.getFileName().toString(), null, version, path, true));
                    }
                }
            }
        }
    }

    /** Eklenti klasöründe "Plugin Name:" başlıklı .php dosyasının Version'ı; bulunamazsa readme.txt Stable tag. */
    private static String pluginVersion(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".php")).sorted().toList()) {
                String h = header(f);
                if (PLUGIN_NAME.matcher(h).find()) {
                    String v = group(HEADER_VERSION, h);
                    if (v != null) return v;
                }
            }
        }
        Path readme = dir.resolve("readme.txt");
        return Files.isRegularFile(readme) ? group(STABLE_TAG, header(readme)) : null;
    }

    // plugins/hello.php gibi tek dosyalık eklenti; index.php gibi başlıksız dosyalar atlanır
    private static String singleFilePluginVersion(Path file) throws IOException {
        if (!file.toString().endsWith(".php")) return null;
        String h = header(file);
        return PLUGIN_NAME.matcher(h).find() ? group(HEADER_VERSION, h) : null;
    }

    private static String header(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return new String(in.readNBytes(HEADER_BYTES), StandardCharsets.UTF_8);
        }
    }

    private static String group(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
