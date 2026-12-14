package com.ahmtcnmn.engine.inventory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Bir sunucunun envanteri: işletim sistemi ve sıralanmış yazılım listesi. Agent ile Manager aynı hash'i hesaplar;
 * Agent hash'i her heartbeat'te gönderir, Manager kendisindekinden farklıysa envanteri ister.
 * os: /etc/os-release'ten (ID, VERSION_ID, VERSION_CODENAME, PRETTY_NAME); okunamazsa null.
 */
public record Inventory(OsInfo os, List<InventoryItem> items) {

    public record OsInfo(String id, String versionId, String codename, String prettyName) {}

    private static final Comparator<InventoryItem> ORDER = Comparator
            .comparing((InventoryItem i) -> i.ecosystem().yamlName())
            .thenComparing(InventoryItem::name)
            .thenComparing(i -> Objects.toString(i.path(), ""))
            .thenComparing(InventoryItem::version);

    /** Aynı içerik her zaman aynı sırada (hash'in Agent ve Manager'da aynı çıkması için). */
    public static Inventory of(OsInfo os, List<InventoryItem> items) {
        return new Inventory(os, items.stream().distinct().sorted(ORDER).toList());
    }

    /** İçeriğin SHA-256 özeti (64 hex karakter). */
    public String hash() {
        StringBuilder sb = new StringBuilder();
        if (os != null) {
            sb.append("os\t").append(os.id()).append('\t').append(os.versionId()).append('\t').append(os.codename()).append('\n');
        }
        for (InventoryItem i : items.stream().sorted(ORDER).toList()) {
            sb.append(i.ecosystem().yamlName()).append('\t').append(i.name()).append('\t').append(Objects.toString(i.sourceName(), ""))
                    .append('\t').append(i.version()).append('\t').append(Objects.toString(i.path(), "")).append('\t')
                    .append(i.exposed() ? '1' : '0').append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
