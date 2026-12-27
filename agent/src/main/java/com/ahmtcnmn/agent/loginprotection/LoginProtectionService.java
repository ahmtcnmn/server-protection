package com.ahmtcnmn.agent.loginprotection;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginConfig;
import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginStatus;
import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginSuccess;
import com.ahmtcnmn.agent.Libs.ColorLogger;
import com.ahmtcnmn.agent.client.ManagerConnection;
import com.ahmtcnmn.engine.ParsedLine;

import jakarta.annotation.PreDestroy;

/**
 * Giriş koruması (Madde 18d): Manager'daki ayarı çeker, nginx dosyalarını sabit şablonla yazar, nginx -t ile doğrular;
 * hata olursa eski dosyaları geri koyar ve reload etmez. Agent yalnız kendi dosyalarını yazar (http seviyesinde tek dosya,
 * site başına server parçası ve htpasswd); vhost'lara include satırını bir kerelik kurulumda kullanıcı ekler, Agent
 * yalnız varlığını kontrol eder. Doğru girişi (korunan yolda 2xx + kullanıcı adı dolu) Manager'a bildirir.
 * agent.login-protection.enabled=false (varsayılan) iken nginx'e hiç dokunmaz.
 */
@Service
public class LoginProtectionService {

    private static final Duration LOGIN_DEDUP = Duration.ofMinutes(30);
    private static final long NGINX_TIMEOUT_SECONDS = 30;
    private static final int MAX_ERROR = 600;

    private final RestClient restClient;
    private final boolean enabled;
    private final Path httpConf;
    private final Path dir;                // htpasswd dosyaları + yönetilen site listesi
    private final String serverConfPattern; // site başına server parçası ({site}); aaPanel'de sitenin extension klasörü
    private final String nginx;
    private final String vhostPattern;
    private final String logPattern;
    private final String group;
    private final String apiKey;

    private volatile DtoAgentLoginConfig applied;          // son başarıyla uygulanan ayar
    private volatile List<String> missingInclude = List.of();
    private volatile String reportedVersion;               // aynı sonucu her heartbeat'te tekrar bildirmeyelim
    private volatile Instant reportedAt = Instant.EPOCH;
    // Reddedilen sürüm bu süre sonra yeniden denenir (nginx başka bir sebeple bozuktuysa düzelince kendiliğinden uygulansın)
    private static final Duration RETRY_REJECTED = Duration.ofMinutes(10);
    private final Map<String, Instant> lastLogin = new ConcurrentHashMap<>();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "login-success");
        t.setDaemon(true);
        return t;
    });

    public LoginProtectionService(RestClient restClient,
                                  @Value("${agent.login-protection.enabled:false}") boolean enabled,
                                  @Value("${agent.login-protection.http-conf:/etc/nginx/conf.d/sentinel-login.conf}") String httpConf,
                                  @Value("${agent.login-protection.dir:/etc/nginx/sentinel}") String dir,
                                  @Value("${agent.login-protection.server-conf:/etc/nginx/sentinel/{site}.conf}") String serverConfPattern,
                                  @Value("${agent.login-protection.nginx:nginx}") String nginx,
                                  @Value("${agent.login-protection.vhost-file:/etc/nginx/sites-enabled/{site}}") String vhostPattern,
                                  @Value("${agent.login-protection.log-file:/var/log/nginx/{site}.access.log}") String logPattern,
                                  @Value("${agent.login-protection.htpasswd-group:}") String group,
                                  @Value("${manager.api-key}") String apiKey) {
        this.restClient = restClient;
        this.enabled = enabled;
        this.httpConf = Path.of(httpConf);
        this.dir = Path.of(dir);
        this.serverConfPattern = serverConfPattern;
        this.nginx = nginx;
        this.vhostPattern = vhostPattern;
        this.logPattern = logPattern;
        this.group = group;
        this.apiKey = apiKey;
    }

    // ---------------------------------------------------------------- senkron (heartbeat'ten)

    public void sync(String managerVersion) {
        if (managerVersion == null) return;
        boolean same = applied != null && managerVersion.equals(applied.version());
        if (same) {
            // Ayar aynı; include durumu değişmiş olabilir (aaPanel site ayarını kaydedince satırı silebilir)
            List<String> missing = checkIncludes(applied);
            if (!missing.equals(missingInclude)) {
                missingInclude = missing;
                warnMissing(missing);
                report(new DtoAgentLoginStatus(applied.version(), applied.version(), null, missing));
            }
            return;
        }
        if (!enabled) {
            if (!managerVersion.equals(reportedVersion)) {
                reportedVersion = managerVersion;
                ColorLogger.warn("GİRİŞ", "Manager'da giriş koruması ayarı var ama bu Agent'ta kapalı (agent.login-protection.enabled=false)");
                report(new DtoAgentLoginStatus(null, managerVersion,
                        "Agent'ta kapalı: /opt/sentinel/application.properties içinde agent.login-protection.enabled=true gerekli", List.of()));
            }
            return;
        }
        // bu sürüm daha önce denendi ve reddedildi: 10 dk'da bir yeniden dene
        if (managerVersion.equals(reportedVersion) && Duration.between(reportedAt, Instant.now()).compareTo(RETRY_REJECTED) < 0) return;
        DtoAgentLoginConfig config;
        try {
            config = restClient.get().uri("/api/agent/login-protection").header("X-API-KEY", apiKey)
                    .retrieve().body(DtoAgentLoginConfig.class);
        } catch (Exception e) {
            ColorLogger.warn("GİRİŞ", "Giriş koruması ayarı indirilemedi, sonraki heartbeat'te tekrar: " + ManagerConnection.describe(e));
            return;
        }
        String error = apply(config);
        reportedVersion = config == null ? managerVersion : config.version();
        reportedAt = Instant.now();
        if (error != null) {
            ColorLogger.error("GİRİŞ", "Giriş koruması uygulanamadı, eski ayar korunuyor: " + error);
            report(new DtoAgentLoginStatus(applied == null ? null : applied.version(), reportedVersion, cut(error), missingInclude));
        } else {
            report(new DtoAgentLoginStatus(applied.version(), applied.version(), null, missingInclude));
        }
    }

    /** Ayarı dosyalara yazar. Başarılıysa null, değilse hata (dosyalar eski haline döner). */
    String apply(DtoAgentLoginConfig config) {
        String invalid = NginxLoginRenderer.validate(config);
        if (invalid != null) return "ayar doğrulanamadı: " + invalid;
        if (group.isBlank()) {
            // htpasswd herkese okunur (0644) kalmasın: nginx worker'ın grubu verilmeli, dosya 0640 root:<grup>
            return "agent.login-protection.htpasswd-group ayarı gerekli (nginx worker'ın grubu; aaPanel'de www, Ubuntu nginx'te www-data)";
        }

        Map<Path, String> target = new LinkedHashMap<>();
        target.put(httpConf, NginxLoginRenderer.httpConf(config));
        List<String> current = new ArrayList<>();
        for (DtoAgentLoginConfig.Site s : config.sites()) {
            current.add(s.serverName());
            Path htpasswd = htpasswdPath(s.serverName());
            target.put(serverConfPath(s.serverName()), NginxLoginRenderer.serverConf(s, htpasswd.toString()));
            target.put(htpasswd, s.enabled() ? NginxLoginRenderer.htpasswd(s) : null);
        }
        // Manager'dan silinmiş siteler: include vhost'ta kalabilir, server parçası boş kalır; htpasswd silinir
        for (String old : ownSites()) {
            if (!current.contains(old)) {
                target.put(serverConfPath(old), NginxLoginRenderer.serverConf(null, null));
                target.put(htpasswdPath(old), null);
            }
        }
        // Yönetilen siteler (silinenler de: server parçası boş kalır, include sürer) — sonraki uygulamada temizlik için
        java.util.TreeSet<String> managed = new java.util.TreeSet<>(current);
        managed.addAll(ownSites());
        target.put(dir.resolve(MANAGED_LIST), String.join("\n", managed) + "\n");

        Map<Path, String> backup = new LinkedHashMap<>();
        boolean changed = false;
        try {
            for (Map.Entry<Path, String> e : target.entrySet()) {
                String before = Files.exists(e.getKey()) ? Files.readString(e.getKey(), StandardCharsets.UTF_8) : null;
                backup.put(e.getKey(), before);
                if (!Objects.equals(before, e.getValue())) changed = true;
            }
            if (!changed) {
                applied = config;
                missingInclude = checkIncludes(config);
                warnMissing(missingInclude);
                return null;
            }
            Files.createDirectories(dir);
            for (Map.Entry<Path, String> e : target.entrySet()) {
                if (e.getValue() != null) Files.createDirectories(e.getKey().getParent());
                write(e.getKey(), e.getValue());
            }
        } catch (IOException e) {
            restore(backup);
            return "dosya yazılamadı: " + e.getMessage();
        }

        Result test = run(nginx, "-t");
        if (!test.ok()) {
            restore(backup);
            Result again = run(nginx, "-t");
            return "nginx -t başarısız, eski dosyalar geri kondu" + (again.ok() ? "" : " (eski ayar da geçmiyor!)") + ": " + lastLines(test.output());
        }
        Result reload = run(nginx, "-s", "reload");
        if (!reload.ok()) {
            return "nginx -t geçti ama reload başarısız: " + lastLines(reload.output());
        }
        applied = config;
        missingInclude = checkIncludes(config);
        long on = config.sites().stream().filter(DtoAgentLoginConfig.Site::enabled).count();
        ColorLogger.success("GİRİŞ", "Giriş koruması uygulandı: " + on + " açık site (nginx reload)");
        warnMissing(missingInclude);
        return null;
    }

    // ---------------------------------------------------------------- doğru giriş (log satırından)

    /** Her ayrıştırılan satır: korunan yolda doğru giriş ise IP'yi Manager'a bildirir (siteye ayarlı süre kadar güven). */
    public void onLine(String source, ParsedLine line) {
        String serverName = loginSite(source, line);
        String ip = line.field("sourceIp");
        if (serverName == null || ip == null) return;
        String key = serverName + "|" + ip;
        Instant now = Instant.now();
        Instant last = lastLogin.get(key);
        if (last != null && Duration.between(last, now).compareTo(LOGIN_DEDUP) < 0) return;
        lastLogin.put(key, now);
        if (lastLogin.size() > 10_000) lastLogin.clear();
        sender.submit(() -> {
            try {
                restClient.post().uri("/api/agent/login-protection/login").header("X-API-KEY", apiKey)
                        .contentType(MediaType.APPLICATION_JSON).body(new DtoAgentLoginSuccess(serverName, ip))
                        .retrieve().toBodilessEntity();
                ColorLogger.success("GİRİŞ", "Doğru giriş: " + ip + " @ " + serverName + " → kısmi güven");
            } catch (Exception e) {
                lastLogin.remove(key);
                ColorLogger.warn("GİRİŞ", "Doğru giriş bildirilemedi: " + ManagerConnection.describe(e));
            }
        });
    }

    /**
     * Satır, uygulanmış ve gerçekten devrede olan bir sitenin korunan yolunda doğru giriş mi? Sitenin adını döner.
     * Koruma devrede değilse (include yok) 200 sahte Authorization başlığıyla da alınır: o durumda güven üretilmez.
     */
    String loginSite(String source, ParsedLine line) {
        DtoAgentLoginConfig cfg = applied;
        if (cfg == null || source == null) return null;
        String user = line.field("user");
        if (user == null || user.isEmpty() || user.equals("-")) return null;
        // Yalnız 2xx: 3xx parola kontrolünden önce de üretilebilir (server seviyesinde rewrite/return, ör. aaPanel HTTPS
        // yönlendirmesi) ve o istekte kullanıcı adı sahte başlıktan gelir (güvenlik incelemesi, 2026-12-27)
        String status = line.field("status");
        if (status == null || !status.startsWith("2")) return null;
        for (DtoAgentLoginConfig.Site s : cfg.sites()) {
            if (!s.enabled() || missingInclude.contains(s.serverName())) continue;
            if (!source.equals(logPattern.replace("{site}", s.serverName()))) continue;
            if (NginxLoginRenderer.isProtected(s, line.field("url"))) return s.serverName();
        }
        return null;
    }

    // ---------------------------------------------------------------- yardımcılar

    static final String MANAGED_LIST = "managed-sites";

    Path serverConfPath(String site) {
        return Path.of(serverConfPattern.replace("{site}", site));
    }

    Path htpasswdPath(String site) {
        return dir.resolve(site + ".htpasswd");
    }

    /** Daha önce yazdığımız sitelerin listesi (dir/managed-sites). */
    private List<String> ownSites() {
        Path list = dir.resolve(MANAGED_LIST);
        if (!Files.isRegularFile(list)) return List.of();
        try {
            return Files.readAllLines(list, StandardCharsets.UTF_8).stream().map(String::trim)
                    .filter(l -> !l.isEmpty() && NginxLoginRenderer.validServerName(l)).toList();
        } catch (IOException e) {
            ColorLogger.warn("GİRİŞ", "Site listesi okunamadı: " + list + " (" + e.getMessage() + ")");
            return List.of();
        }
    }

    /** Açık sitelerden vhost'unda include satırı olmayanlar. */
    List<String> checkIncludes(DtoAgentLoginConfig config) {
        List<String> missing = new ArrayList<>();
        for (DtoAgentLoginConfig.Site s : config.sites()) {
            if (!s.enabled()) continue;
            Path vhost = Path.of(vhostPattern.replace("{site}", s.serverName()));
            Path conf = serverConfPath(s.serverName());
            boolean found = false;
            try {
                if (Files.isRegularFile(vhost)) {
                    found = Files.readAllLines(vhost, StandardCharsets.UTF_8).stream().map(String::trim)
                            .anyMatch(l -> includes(l, conf));
                }
            } catch (IOException e) {
                found = false;
            }
            if (!found) missing.add(s.serverName());
        }
        return List.copyOf(missing);
    }

    /**
     * "include <yol>;" satırı parçayı içeriyor mu: tam yol ya da aynı klasörün "*.conf" glob'u (aaPanel'in
     * include …/extension/<site>/*.conf satırı). Yorum satırı sayılmaz.
     */
    static boolean includes(String line, Path conf) {
        if (!line.startsWith("include ")) return false;
        String target = line.substring("include ".length()).trim();
        if (target.endsWith(";")) target = target.substring(0, target.length() - 1).trim();
        if (target.equals(conf.toString())) return true;
        return target.endsWith("/*.conf") && conf.getFileName().toString().endsWith(".conf")
                && Path.of(target).getParent().equals(conf.getParent());
    }

    private void warnMissing(List<String> missing) {
        for (String site : missing) {
            ColorLogger.warn("GİRİŞ", site + ": vhost'ta include yok, koruma devrede değil → server bloğuna ekleyin: include "
                    + serverConfPath(site) + ";");
        }
    }

    private void write(Path path, String content) throws IOException {
        if (content == null) {
            Files.deleteIfExists(path);
            return;
        }
        Path tmp = path.resolveSibling("." + path.getFileName() + ".tmp");
        boolean secret = path.getFileName().toString().endsWith(".htpasswd");
        Files.deleteIfExists(tmp);
        if (secret && Files.getFileAttributeView(path.getParent(), PosixFileAttributeView.class) != null) {
            // içerik yazılmadan önce yalnız sahip okuyabilsin; grup ve 0640 sonra verilir (hata → yazma başarısız, geri alınır)
            Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        permissions(tmp, secret);
        try {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** htpasswd: 0640 root:<htpasswd-group> (nginx worker okur, başkası okuyamaz); ayarlanamazsa hata (fail closed). Diğerleri 0644. */
    private void permissions(Path p, boolean secret) throws IOException {
        PosixFileAttributeView view = Files.getFileAttributeView(p, PosixFileAttributeView.class);
        if (view == null) return;
        if (secret) {
            GroupPrincipal g = p.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByGroupName(group);
            view.setGroup(g);
            view.setPermissions(PosixFilePermissions.fromString("rw-r-----"));
        } else {
            view.setPermissions(PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    private void restore(Map<Path, String> backup) {
        for (Map.Entry<Path, String> e : backup.entrySet()) {
            try {
                write(e.getKey(), e.getValue());
            } catch (IOException ex) {
                ColorLogger.error("GİRİŞ", "Geri yüklenemedi: " + e.getKey() + " (" + ex.getMessage() + ")");
            }
        }
    }

    private void report(DtoAgentLoginStatus status) {
        try {
            restClient.post().uri("/api/agent/login-protection/status").header("X-API-KEY", apiKey)
                    .contentType(MediaType.APPLICATION_JSON).body(status).retrieve().toBodilessEntity();
        } catch (Exception e) {
            reportedVersion = null; // bildirilemedi: sonraki heartbeat'te yeniden dene
            ColorLogger.warn("GİRİŞ", "Durum bildirilemedi: " + ManagerConnection.describe(e));
        }
    }

    record Result(boolean ok, String output) {}

    Result run(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            p.getOutputStream().close();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(NGINX_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(false, command[0] + " " + NGINX_TIMEOUT_SECONDS + " sn'de bitmedi");
            }
            return new Result(p.exitValue() == 0, new String(out, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new Result(false, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, "kesildi");
        }
    }

    private static String lastLines(String output) {
        if (output == null) return "";
        String[] lines = output.strip().split("\n");
        String tail = String.join(" | ", java.util.Arrays.copyOfRange(lines, Math.max(0, lines.length - 3), lines.length));
        return cut(tail);
    }

    private static String cut(String s) {
        return s == null || s.length() <= MAX_ERROR ? s : s.substring(0, MAX_ERROR);
    }

    Optional<DtoAgentLoginConfig> applied() {
        return Optional.ofNullable(applied);
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }
}
