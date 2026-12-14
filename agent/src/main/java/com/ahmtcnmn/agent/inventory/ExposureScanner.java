package com.ahmtcnmn.agent.inventory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * İnternete açık paketleri bulur: dinleyen TCP soketleri (ss -ltnpH) → süreç (/proc/&lt;pid&gt;/exe) → paket (dpkg -S).
 * Yalnız yerel adreste (127.0.0.1, ::1) dinleyenler açık sayılmaz. Root değilse ss başka kullanıcıların süreçlerini
 * göstermez; o durumda liste eksik kalır (log'a yazılır).
 */
@Component
public class ExposureScanner {

    // users:(("nginx",pid=1234,fd=6),...)
    private static final Pattern PID = Pattern.compile("pid=(\\d+)");

    /** Dinleyen süreçlerin dpkg kaynak paket adları; Linux değilse ya da ss yoksa boş. */
    public Set<String> exposedSourcePackages() throws Exception {
        if (!Files.isDirectory(Path.of("/proc")) || !Files.isExecutable(Path.of("/usr/bin/ss"))) {
            return Set.of();
        }
        Shell.Result ss = Shell.run("ss", "-ltnpH");
        if (!ss.ok()) return Set.of();
        Set<String> exes = new HashSet<>();
        for (String line : ss.output().split("\n")) {
            String[] cols = line.trim().split("\\s+");
            if (cols.length < 4 || isLoopback(cols[3])) continue;
            Matcher m = PID.matcher(line);
            while (m.find()) {
                try {
                    exes.add(Files.readSymbolicLink(Path.of("/proc", m.group(1), "exe")).toString());
                } catch (Exception e) {
                    // süreç bitmiş ya da izin yok
                }
            }
        }
        Set<String> sources = new HashSet<>();
        for (String exe : exes) {
            Shell.Result owner = Shell.run("dpkg", "-S", exe);
            if (!owner.ok()) continue;   // pakete ait olmayan ikili (ör. /opt altındaki jar'ın java'sı değil, elle kurulmuş)
            // "nginx-core: /usr/sbin/nginx" → nginx-core → kaynak paket
            String pkg = owner.output().split(":", 2)[0].trim();
            Shell.Result src = Shell.run("dpkg-query", "-W", "-f", "${source:Package}", pkg);
            sources.add(src.ok() && !src.output().isBlank() ? src.output().trim() : pkg);
        }
        return sources;
    }

    // ss yerel adres sütunu: 127.0.0.1:631, [::1]:631, 0.0.0.0:80, *:80, [::]:443
    static boolean isLoopback(String local) {
        return local.startsWith("127.") || local.startsWith("[::1]") || local.startsWith("::1:");
    }
}
