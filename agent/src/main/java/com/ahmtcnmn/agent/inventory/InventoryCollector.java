package com.ahmtcnmn.agent.inventory;

import java.util.List;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;

/**
 * Bir yazılım kaynağının toplayıcısı (Madde 17.2). İşletim sisteminden bağımsız: her toplayıcı kendi kaynağı bu
 * sunucuda var mı diye bakar (available), yoksa atlanır. V1: dpkg, WordPress, lockfile'lar. Windows (V2) aynı arayüzle eklenir.
 */
public interface InventoryCollector {

    /** Log için kısa ad (dpkg, wordpress, lockfile). */
    String name();

    boolean available(Inventory.OsInfo os);

    /** Hata olursa istisna fırlatır; InventoryService o toplayıcıyı bu tur atlar, diğerleri devam eder. */
    List<InventoryItem> collect(Inventory.OsInfo os) throws Exception;
}
