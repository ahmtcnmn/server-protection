package com.ahmtcnmn.agent.inventory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;

/**
 * Debian/Ubuntu kurulu paketleri (dpkg-query; root gerekmez). Yalnız "ii" (kurulu) durumdakiler alınır.
 * Kaynak paket adı ve sürümü de okunur: Ubuntu/Debian açıkları OSV'de kaynak paketle kayıtlı (libssl3 → openssl).
 * Öğenin sürümü kaynak sürümdür (binNMU gibi ikili sürüm farklarında açık kaydıyla karşılaştırılan sürüm budur).
 */
@Component
public class DpkgCollector implements InventoryCollector {

    private static final String FORMAT = "${Package}\\t${Version}\\t${source:Package}\\t${source:Version}\\t${db:Status-Abbrev}\\n";

    @Override
    public String name() {
        return "dpkg";
    }

    @Override
    public boolean available(Inventory.OsInfo os) {
        return os != null && ecosystem(os) != null && Files.isExecutable(Path.of("/usr/bin/dpkg-query"));
    }

    @Override
    public List<InventoryItem> collect(Inventory.OsInfo os) throws Exception {
        Shell.Result r = Shell.run("dpkg-query", "-W", "-f", FORMAT);
        if (!r.ok()) {
            throw new IllegalStateException("dpkg-query exit " + r.exitCode());
        }
        return parse(r.output(), ecosystem(os));
    }

    static List<InventoryItem> parse(String output, Ecosystem ecosystem) {
        List<InventoryItem> items = new ArrayList<>();
        for (String line : output.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 5 || !f[4].trim().equals("ii")) continue;
            String name = f[0].contains(":") ? f[0].substring(0, f[0].indexOf(':')) : f[0];   // libc6:amd64 → libc6
            String source = f[2].isBlank() ? name : f[2];
            String version = f[3].isBlank() ? f[1] : f[3];
            items.add(new InventoryItem(ecosystem, name, source, version, null, false));
        }
        return items;
    }

    private static Ecosystem ecosystem(Inventory.OsInfo os) {
        if ("ubuntu".equals(os.id())) return Ecosystem.UBUNTU;
        if ("debian".equals(os.id())) return Ecosystem.DEBIAN;
        return null;
    }
}
