package com.ahmtcnmn.engine.inventory;

import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

/**
 * Sunucuda kurulu bir yazılım (Madde 17.2). Agent toplar, Manager saklar ve zafiyet verisiyle eşleştirir.
 * sourceName: Debian/Ubuntu'da kaynak paket adı (OSV açıkları bununla kayıtlı; ikili paketle aynıysa da yazılır), diğerlerinde null.
 * path: yazılımın bulunduğu yer (WordPress kökü, lockfile yolu); dpkg paketlerinde null.
 * exposed: internetten erişilebilir (dinleyen bir sürecin paketi ya da web kökündeki yazılım).
 */
public record InventoryItem(Ecosystem ecosystem, String name, String sourceName, String version, String path, boolean exposed) {

    public InventoryItem withExposed(boolean value) {
        return new InventoryItem(ecosystem, name, sourceName, version, path, value);
    }
}
