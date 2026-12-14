package com.ahmtcnmn.agent.inventory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import com.ahmtcnmn.engine.inventory.Inventory;

/** /etc/os-release'i okur (ID, VERSION_ID, VERSION_CODENAME, PRETTY_NAME). Linux dışında null. */
final class OsRelease {

    private OsRelease() {}

    static Inventory.OsInfo read(Path file) {
        if (!Files.isRegularFile(file)) return null;
        Map<String, String> values = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file)) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.startsWith("#")) continue;
                values.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim().replaceAll("^\"|\"$", ""));
            }
        } catch (IOException e) {
            return null;
        }
        String id = values.get("ID");
        // Ubuntu/Debian türevleri (Mint, Pop!_OS) ID_LIKE ile tanınır
        String like = values.getOrDefault("ID_LIKE", "");
        if (id != null && !id.equals("ubuntu") && !id.equals("debian")) {
            if (like.contains("ubuntu")) id = "ubuntu";
            else if (like.contains("debian")) id = "debian";
        }
        return new Inventory.OsInfo(id, values.get("VERSION_ID"), values.get("VERSION_CODENAME"), values.get("PRETTY_NAME"));
    }
}
