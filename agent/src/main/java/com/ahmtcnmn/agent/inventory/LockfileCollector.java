package com.ahmtcnmn.agent.inventory;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Web köklerindeki uygulama bağımlılıkları (lockfile): composer.lock (Packagist), package-lock.json (npm),
 * requirements.txt (yalnız ad==sürüm satırları) ve poetry.lock (PyPI). Lockfile kurulu sürümü verir; package.json
 * gibi aralık yazan dosyalar okunmaz. node_modules, vendor ve gizli klasörlere inilmez.
 */
@Component
public class LockfileCollector implements InventoryCollector {

    private static final Set<String> SKIP_DIRS = Set.of("node_modules", "vendor", "wp-content", "wp-includes", "wp-admin");
    private static final int MAX_DEPTH = 4;
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Pattern REQUIREMENT = Pattern.compile("^\\s*([A-Za-z0-9][A-Za-z0-9._-]*)(?:\\[[^\\]]*])?\\s*==\\s*([A-Za-z0-9.!+_-]+)");
    private static final Pattern POETRY_NAME = Pattern.compile("^name\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern POETRY_VERSION = Pattern.compile("^version\\s*=\\s*\"([^\"]+)\"");

    private final List<Path> webRoots;
    private final ObjectMapper objectMapper;

    public LockfileCollector(@Value("${agent.inventory.web-roots:}") List<String> webRoots, ObjectMapper objectMapper) {
        this.webRoots = webRoots.stream().map(String::trim).filter(s -> !s.isEmpty()).map(Path::of).toList();
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "lockfile";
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
            Files.walkFileTree(root, EnumSet.noneOf(java.nio.file.FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    return !dir.equals(root) && (SKIP_DIRS.contains(n) || n.startsWith(".")) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.size() > MAX_BYTES) return FileVisitResult.CONTINUE;
                    try {
                        parse(file, items);
                    } catch (IOException | RuntimeException e) {
                        // bozuk bir lockfile diğerlerini engellemesin
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return items;
    }

    void parse(Path file, List<InventoryItem> items) throws IOException {
        String path = file.toAbsolutePath().normalize().toString();
        switch (file.getFileName().toString()) {
            case "composer.lock" -> {
                JsonNode doc = objectMapper.readTree(Files.readString(file));
                for (String section : List.of("packages", "packages-dev")) {
                    for (JsonNode p : doc.path(section)) {
                        add(items, Ecosystem.PACKAGIST, p.path("name").asString(""), p.path("version").asString(""), path);
                    }
                }
            }
            case "package-lock.json" -> {
                JsonNode doc = objectMapper.readTree(Files.readString(file));
                JsonNode packages = doc.path("packages");
                if (packages.isObject()) {
                    // lockfileVersion 2/3: "node_modules/a/node_modules/@s/b" → @s/b; "" kökü atlanır
                    for (Map.Entry<String, JsonNode> e : packages.properties()) {
                        int i = e.getKey().lastIndexOf("node_modules/");
                        if (i < 0) continue;
                        add(items, Ecosystem.NPM, e.getKey().substring(i + "node_modules/".length()), e.getValue().path("version").asString(""), path);
                    }
                } else {
                    walkV1(doc.path("dependencies"), items, path);
                }
            }
            case "requirements.txt" -> {
                for (String line : Files.readAllLines(file)) {
                    Matcher m = REQUIREMENT.matcher(line);
                    if (m.find()) add(items, Ecosystem.PYPI, m.group(1), m.group(2), path);
                }
            }
            case "poetry.lock" -> {
                String name = null;
                for (String line : Files.readAllLines(file)) {
                    if (line.startsWith("[[package]]")) name = null;
                    Matcher n = POETRY_NAME.matcher(line);
                    if (n.find()) name = n.group(1);
                    Matcher v = POETRY_VERSION.matcher(line);
                    if (v.find() && name != null) {
                        add(items, Ecosystem.PYPI, name, v.group(1), path);
                        name = null;
                    }
                }
            }
            default -> { }
        }
    }

    // lockfileVersion 1: iç içe "dependencies"
    private void walkV1(JsonNode deps, List<InventoryItem> items, String path) {
        for (Map.Entry<String, JsonNode> e : deps.properties()) {
            add(items, Ecosystem.NPM, e.getKey(), e.getValue().path("version").asString(""), path);
            walkV1(e.getValue().path("dependencies"), items, path);
        }
    }

    private static void add(List<InventoryItem> items, Ecosystem ecosystem, String name, String version, String path) {
        if (name.isBlank() || version.isBlank()) return;
        items.add(new InventoryItem(ecosystem, name, null, version.startsWith("v") ? version.substring(1) : version, path, true));
    }
}
