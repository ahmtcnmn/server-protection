package com.ahmtcnmn.agent.inventory;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.ahmtcnmn.agent.Libs.ColorLogger;
import com.ahmtcnmn.agent.client.ManagerConnection;
import com.ahmtcnmn.agent.service.MyRestClient;
import com.ahmtcnmn.engine.CompiledDetector;
import com.ahmtcnmn.engine.RuleSet;
import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec;

/**
 * Sunucunun yazılım envanteri (Madde 17.2). Saatte bir toplanır (agent.inventory.interval-ms). Hash her heartbeat'te
 * gider; envanterin kendisi yalnız hash değiştiğinde, Manager istediğinde ya da 24 saatte bir gönderilir.
 * Gönderilemezse sonraki heartbeat'te yeniden denenir (kuyruk yok: son durum yeterli).
 *
 * Sanal yamaları da açıp kapar: appliesTo yazılmış bir kural, envanterde hedeflerinden birine uyan yazılım varsa çalışır.
 * Envanter henüz toplanmadıysa bu kurallar kapalıdır.
 */
@Service
public class InventoryService {

    private static final Duration RESEND_AFTER = Duration.ofHours(24);

    private final List<InventoryCollector> collectors;
    private final ExposureScanner exposureScanner;
    private final MyRestClient myRestClient;
    private final String inventoryUrl;

    private volatile Inventory current;
    private volatile String currentHash;
    private String lastSentHash;
    private Instant lastSentAt;

    /** Sanal yama durumunun hesaplandığı kural seti + envanter; ikisinden biri değişince yeniden hesaplanır. */
    private record Activation(RuleSet rules, Inventory inventory, Set<String> active) {}
    private volatile Activation activation;

    public InventoryService(List<InventoryCollector> collectors, ExposureScanner exposureScanner, MyRestClient myRestClient,
            @Value("${manager.inventory-url:/api/agent/inventory}") String inventoryUrl) {
        this.collectors = collectors;
        this.exposureScanner = exposureScanner;
        this.myRestClient = myRestClient;
        this.inventoryUrl = inventoryUrl;
    }

    /** Heartbeat'te gönderilen hash; envanter henüz toplanmadıysa null. */
    public String hash() {
        return currentHash;
    }

    public Inventory current() {
        return current;
    }

    @Scheduled(initialDelayString = "${agent.inventory.initial-delay-ms:5000}", fixedDelayString = "${agent.inventory.interval-ms:3600000}")
    public void collect() {
        Inventory.OsInfo os = OsRelease.read(Path.of("/etc/os-release"));
        List<InventoryItem> items = new ArrayList<>();
        List<String> summary = new ArrayList<>();
        for (InventoryCollector c : collectors) {
            if (!c.available(os)) continue;
            try {
                List<InventoryItem> found = c.collect(os);
                items.addAll(found);
                summary.add(c.name() + " " + found.size());
            } catch (Exception e) {
                ColorLogger.warn("ENVANTER", c.name() + " toplanamadı: " + ColorLogger.cut(String.valueOf(e.getMessage()), 100));
            }
        }
        items = markExposed(items);
        Inventory inventory = Inventory.of(os, items);
        String hash = inventory.hash();
        boolean changed = !hash.equals(currentHash);
        current = inventory;
        currentHash = hash;
        if (changed) {
            ColorLogger.info("ENVANTER", inventory.items().size() + " yazılım ("
                    + (summary.isEmpty() ? "toplayıcı yok: dpkg bulunamadı, agent.inventory.web-roots boş" : String.join(", ", summary))
                    + ", " + inventory.items().stream().filter(InventoryItem::exposed).count() + " internete açık)"
                    + (os != null && os.prettyName() != null ? " — " + os.prettyName() : ""));
        }
    }

    private List<InventoryItem> markExposed(List<InventoryItem> items) {
        Set<String> exposedSources;
        try {
            exposedSources = exposureScanner.exposedSourcePackages();
        } catch (Exception e) {
            ColorLogger.warn("ENVANTER", "Dinleyen süreçler okunamadı (internete açıklık eksik): " + ColorLogger.cut(String.valueOf(e.getMessage()), 80));
            return items;
        }
        if (exposedSources.isEmpty()) return items;
        return items.stream()
                .map(i -> !i.exposed() && i.sourceName() != null && exposedSources.contains(i.sourceName()) ? i.withExposed(true) : i)
                .toList();
    }

    /**
     * Başarılı heartbeat'ten sonra çağrılır. Hash değiştiyse, Manager istediyse ya da son gönderimden 24 saat geçtiyse
     * envanteri gönderir.
     */
    public synchronized void sendIfNeeded(boolean requested) {
        Inventory inventory = current;
        String hash = currentHash;
        if (inventory == null) return;
        boolean due = requested || !hash.equals(lastSentHash) || lastSentAt == null
                || lastSentAt.isBefore(Instant.now().minus(RESEND_AFTER));
        if (!due) return;
        try {
            myRestClient.postRestClient(inventoryUrl, inventory);
            lastSentHash = hash;
            lastSentAt = Instant.now();
            ColorLogger.success("ENVANTER", "Manager'a gönderildi: " + inventory.items().size() + " yazılım (hash " + hash.substring(0, 8) + ")"
                    + (requested ? ", Manager istedi" : ""));
        } catch (Exception e) {
            ColorLogger.warn("ENVANTER", "Manager'a gönderilemedi, sonraki heartbeat'te tekrar denenecek: " + ManagerConnection.describe(e));
        }
    }

    /** appliesTo'su olmayan kural her zaman çalışır; olan kural envanterde hedeflerinden birine uyan yazılım varsa çalışır. */
    public boolean isActive(RuleSet rules, CompiledDetector detector) {
        if (detector.spec().appliesTo().isEmpty()) return true;
        Activation a = activation;
        if (a == null || a.rules() != rules || a.inventory() != current) {
            a = recompute(rules);
        }
        return a.active().contains(detector.name());
    }

    private synchronized Activation recompute(RuleSet rules) {
        Activation previous = activation;
        Inventory inventory = current;
        if (previous != null && previous.rules() == rules && previous.inventory() == inventory) return previous;
        Set<String> active = new HashSet<>();
        for (CompiledDetector d : rules.detectors()) {
            if (d.spec().appliesTo().isEmpty()) continue;
            String kind = d.spec().virtualPatch() ? "Sanal yama " : "Kural ";
            InventoryItem hit = null;
            if (inventory != null) {
                for (AppliesToSpec target : d.spec().appliesTo()) {
                    hit = target.firstMatch(inventory.items()).orElse(null);
                    if (hit != null) break;
                }
            }
            boolean was = previous != null && previous.active().contains(d.name());
            if (hit != null) {
                active.add(d.name());
                if (!was) {
                    ColorLogger.success("KURAL", kind + d.name() + " açık: " + hit.ecosystem().yamlName() + " " + hit.name() + " " + hit.version()
                            + (hit.path() != null ? " (" + hit.path() + ")" : "") + " hedef aralıkta");
                }
            } else if (was || previous == null || previous.rules() != rules) {
                ColorLogger.info("KURAL", kind + d.name() + " kapalı: "
                        + (inventory == null ? "envanter henüz toplanmadı" : "sunucuda hedeflenen yazılım/sürüm yok"));
            }
        }
        Activation a = new Activation(rules, inventory, Set.copyOf(active));
        activation = a;
        return a;
    }
}
