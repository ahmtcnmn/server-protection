package com.ahmtcnmn.agent.loginprotection;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginConfig;

/**
 * Giriş koruması ayarından nginx dosyalarını üretir (Madde 18d). Saf sınıf: dosya sistemine dokunmaz, testte doğrudan çağrılır.
 *
 * Neden location + "satisfy any; allow; deny all" değil: wp-login.php için ayrı location sitenin PHP location'ını ezer
 * (PHP çalışmaz, dosya kaynak olarak inebilir) ve server seviyesinde deny all bütün siteyi 403 yapar. Bunun yerine:
 *   http seviyesi (tek dosya): geo ile sabit IP'ler, map ile "$uri korunan yolda mı" → auth_basic realm ya da off
 *   server seviyesi (site başına, vhost'a bir kez include edilir): auth_basic $değişken + auth_basic_user_file
 * Böylece sitenin location/PHP ayarına dokunulmaz; yalnız korunan yollarda parola sorulur. $uri nginx'in çözdüğü yoldur
 * (%2e, // ve .. normalleşmiş), regex büyük/küçük harf duyarsız ve "(/|$)" ile biter (PATH_INFO: /wp-login.php/x da korunur).
 *
 * Güvenlik sınırı: Manager ele geçirilse bile keyfi nginx ayarı yazdırılamasın diye her alan burada da dar bir karakter
 * kümesiyle doğrulanır; geçmeyen ayar hiç yazılmaz.
 */
public final class NginxLoginRenderer {

    public static final String MARKER = "# sentinel-login: Obsidian Sentinel Agent tarafından üretildi; elle değiştirmeyin, panelden yönetilir.";
    public static final String REALM = "Restricted";
    public static final String ALWAYS_EXCLUDED = "/wp-admin/admin-ajax.php";

    private static final Pattern SERVER_NAME =
            Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$");
    private static final Pattern PATH = Pattern.compile("^/[A-Za-z0-9._~/-]{0,200}$");
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._@][A-Za-z0-9._@-]{0,31}$");
    private static final Pattern HASH = Pattern.compile("^\\$6\\$[./0-9A-Za-z]{1,16}\\$[./0-9A-Za-z]{86}$");
    private static final Pattern IPV4 = Pattern.compile("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}(/([89]|[12]\\d|3[0-2]))?$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:]{2,39}(/(3[2-9]|[4-9]\\d|1[01]\\d|12[0-8]))?$");

    private NginxLoginRenderer() {}

    /** Ayarı doğrular; ilk hatayı döner (yoksa null). */
    public static String validate(DtoAgentLoginConfig config) {
        if (config == null || config.version() == null || !config.version().matches("^[0-9a-f]{64}$")) return "ayar sürümü geçersiz";
        if (config.sites() == null) return "site listesi yok";
        java.util.Set<String> names = new java.util.HashSet<>();
        for (DtoAgentLoginConfig.Site s : config.sites()) {
            if (s.serverName() == null || !SERVER_NAME.matcher(s.serverName()).matches()) return "geçersiz server_name: " + s.serverName();
            if (!names.add(s.serverName())) return "aynı site iki kez: " + s.serverName();
            if (s.paths() == null || s.paths().isEmpty() || s.paths().size() > 30) return s.serverName() + ": yol listesi geçersiz";
            for (String p : s.paths()) {
                if (p == null || !PATH.matcher(p).matches() || p.contains("..") || p.contains("//") || p.equalsIgnoreCase(ALWAYS_EXCLUDED)) {
                    return s.serverName() + ": geçersiz yol: " + p;
                }
            }
            if (s.users() == null || s.fixedIps() == null) return s.serverName() + ": kullanıcı/sabit IP listesi yok";
            for (DtoAgentLoginConfig.User u : s.users()) {
                if (u.username() == null || !USERNAME.matcher(u.username()).matches()) return s.serverName() + ": geçersiz kullanıcı adı";
                if (u.passwordHash() == null || !HASH.matcher(u.passwordHash()).matches()) return s.serverName() + ": geçersiz parola hash'i (" + u.username() + ")";
            }
            for (String ip : s.fixedIps()) {
                if (ip == null || !(IPV4.matcher(ip).matches() || (ip.contains(":") && IPV6.matcher(ip).matches()))) {
                    return s.serverName() + ": geçersiz sabit IP: " + ip;
                }
            }
            if (s.enabled() && s.users().isEmpty() && s.fixedIps().isEmpty()) return s.serverName() + ": kullanıcı ya da sabit IP olmadan açık";
            if (s.rememberDays() < 1 || s.rememberDays() > 7) return s.serverName() + ": beni hatırla süresi geçersiz";
        }
        return null;
    }

    public static boolean validServerName(String serverName) {
        return serverName != null && SERVER_NAME.matcher(serverName).matches();
    }

    public static String variable(String serverName) {
        return "sentinel_login_" + serverName.replaceAll("[^a-z0-9]", "_");
    }

    /** http seviyesindeki tek dosya: açık sitelerin geo + map blokları. */
    public static String httpConf(DtoAgentLoginConfig config) {
        StringBuilder sb = new StringBuilder(MARKER).append('\n');
        for (DtoAgentLoginConfig.Site s : config.sites()) {
            if (!s.enabled()) continue;
            String v = variable(s.serverName());
            sb.append("\n# ").append(s.serverName()).append('\n');
            sb.append("geo $").append(v).append("_fixed {\n    default 0;\n");
            for (String ip : s.fixedIps()) sb.append("    ").append(ip).append(" 1;\n");
            sb.append("}\n");
            sb.append("map \"$").append(v).append("_fixed:$uri\" $").append(v).append(" {\n    default off;\n    \"~^1:\" off;\n");
            sb.append("    \"~*^0:").append(regex(ALWAYS_EXCLUDED)).append("\" off;\n");
            for (String p : s.paths()) sb.append("    \"~*^0:").append(regex(p)).append("\" \"").append(REALM).append("\";\n");
            sb.append("}\n");
            // Korunan yola düz HTTP ile gelen istek parola sorulmadan HTTPS'e yönlendirilir (parola şifresiz gitmesin)
            sb.append("map \"$scheme:$uri\" $").append(v).append("_https {\n    default 0;\n");
            sb.append("    \"~*^http:").append(regex(ALWAYS_EXCLUDED)).append("\" 0;\n");
            for (String p : s.paths()) sb.append("    \"~*^http:").append(regex(p)).append("\" 1;\n");
            sb.append("}\n");
        }
        return sb.toString();
    }

    /** Site başına server parçası (vhost'a bir kez include edilir). Kapalı sitede yalnız açıklama: include kalsa da etkisiz. */
    public static String serverConf(DtoAgentLoginConfig.Site s, String htpasswdPath) {
        if (s == null || !s.enabled()) {
            return MARKER + "\n# Giriş koruması kapalı.\n";
        }
        String v = variable(s.serverName());
        // if + return server seviyesinde güvenli (rewrite fazı, auth'tan önce); $server_name sabit: Host başlığıyla açık yönlendirme olmaz
        return MARKER + "\nif ($" + v + "_https) {\n    return 301 https://$server_name$request_uri;\n}\n"
                + "auth_basic $" + v + ";\nauth_basic_user_file " + htpasswdPath + ";\n";
    }

    public static String htpasswd(DtoAgentLoginConfig.Site s) {
        StringBuilder sb = new StringBuilder();
        for (DtoAgentLoginConfig.User u : s.users()) sb.append(u.username()).append(':').append(u.passwordHash()).append('\n');
        return sb.toString();
    }

    /** "/wp-admin/" → "/wp-admin(/|$)", "/wp-login.php" → "/wp-login\.php(/|$)" (yol karakter kümesinde yalnız '.' özel). */
    static String regex(String path) {
        String p = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        return p.replace(".", "\\.") + (p.equals("/") ? "" : "(/|$)");
    }

    /** nginx desenin Java karşılığı: $ yerine \z (Java'da $ satır sonu karakterinden önce de eşleşir). */
    private static Pattern javaPattern(String path) {
        return Pattern.compile("^" + regex(path).toLowerCase(Locale.ROOT).replace("(/|$)", "(/|\\z)"));
    }

    /** Agent'ın doğru giriş tespiti: istek yolu (sorgu hariç, bir kez çözülmüş) korunan yollardan birinde mi? */
    public static boolean isProtected(DtoAgentLoginConfig.Site s, String url) {
        // nginx yolu '#'ta keser (/wp-admin/..#x → /); gerçek tarayıcı parça göndermez: '#' ya da '/' ile başlamayan
        // ham url (mutlak URI, '*') hiçbir zaman korunan sayılmaz (güvenlik incelemesi, 2026-12-27)
        if (url == null || url.indexOf('#') >= 0 || !url.startsWith("/")) return false;
        int q = url.indexOf('?');
        String path = q >= 0 ? url.substring(0, q) : url;
        try {
            path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return false;
        }
        // kontrol ve ASCII dışı karakter (\r, \u0085, \u2028): Java'da $ bunlardan önce de eşleşir, nginx PCRE'de eşleşmez
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 0x20 || c >= 0x7f) return false;
        }
        String collapsed = path.replaceAll("/{2,}", "/");
        // nokta parçaları: nginx $uri'yi çözer (/wp-admin/../index.php → /index.php, korunmaz) ama ham url'de yol korunan
        // gibi görünür; sahte Authorization başlığıyla güven kazanılmasın diye nokta parçalı yol hiçbir zaman korunan sayılmaz
        for (String seg : collapsed.split("/", -1)) {
            if (seg.equals(".") || seg.equals("..")) return false;
        }
        String normalized = collapsed.toLowerCase(Locale.ROOT);
        if (javaPattern(ALWAYS_EXCLUDED).matcher(normalized).find()) return false;
        List<Pattern> patterns = new ArrayList<>();
        for (String p : s.paths()) patterns.add(javaPattern(p));
        return patterns.stream().anyMatch(pt -> pt.matcher(normalized).find());
    }
}
