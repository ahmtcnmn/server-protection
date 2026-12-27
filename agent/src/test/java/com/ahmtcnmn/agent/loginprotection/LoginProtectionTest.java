package com.ahmtcnmn.agent.loginprotection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.client.RestClient;

import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginConfig;
import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginConfig.Site;
import com.ahmtcnmn.agent.Dto.LoginProtection.DtoAgentLoginConfig.User;
import com.ahmtcnmn.agent.Libs.UserMasking;
import com.ahmtcnmn.engine.ParsedLine;

/** Madde 18d: nginx dosyası üretimi, doğrulama (enjeksiyon), uygulama + geri alma, doğru giriş tespiti (nginx ve ağ olmadan). */
class LoginProtectionTest {

    private static final String HASH = "$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1";
    private static final String V1 = "a".repeat(64);
    private static final String V2 = "b".repeat(64);

    private static Site site(boolean enabled) {
        return new Site("lab.example.com", enabled, List.of("/wp-login.php", "/wp-admin/", "/phpmyadmin/"),
                List.of(new User("admin", HASH)), List.of("198.51.100.0/24", "2001:db8::1"), 1);
    }

    private static DtoAgentLoginConfig config(String version, Site... sites) {
        return new DtoAgentLoginConfig(version, List.of(sites));
    }

    // ---------------------------------------------------------------- doğrulama

    @Test
    void validConfigPasses() {
        assertNull(NginxLoginRenderer.validate(config(V1, site(true))));
    }

    @Test
    void injectionAttemptsAreRejected() {
        Site ok = site(true);
        List<Site> bad = List.of(
                new Site("lab.example.com; include /etc/passwd", true, ok.paths(), ok.users(), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, List.of("/a\" off; } server { #"), ok.users(), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, List.of("/wp-admin/admin-ajax.php"), ok.users(), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, List.of("/../etc"), ok.users(), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, ok.paths(), List.of(new User("admin\nroot", HASH)), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, ok.paths(), List.of(new User("-", HASH)), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, ok.paths(), List.of(new User("admin", HASH + "\nroot:" + HASH)), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, ok.paths(), List.of(new User("admin", "plain-password")), ok.fixedIps(), 1),
                new Site(ok.serverName(), true, ok.paths(), ok.users(), List.of("1.2.3.4 1; default 1"), 1),
                new Site(ok.serverName(), true, ok.paths(), ok.users(), List.of("0.0.0.0/0"), 1),
                new Site(ok.serverName(), true, ok.paths(), List.of(), List.of(), 1));
        for (Site s : bad) {
            assertNotNull(NginxLoginRenderer.validate(config(V1, s)), s.toString());
        }
        assertNotNull(NginxLoginRenderer.validate(new DtoAgentLoginConfig("../x", List.of())));
    }

    // ---------------------------------------------------------------- üretilen dosyalar

    @Test
    void httpConfUsesGeoAndMap() {
        String conf = NginxLoginRenderer.httpConf(config(V1, site(true)));
        assertEquals(NginxLoginRenderer.MARKER + "\n"
                + "\n# lab.example.com\n"
                + "geo $sentinel_login_lab_example_com_fixed {\n    default 0;\n    198.51.100.0/24 1;\n    2001:db8::1 1;\n}\n"
                + "map \"$sentinel_login_lab_example_com_fixed:$uri\" $sentinel_login_lab_example_com {\n"
                + "    default off;\n"
                + "    \"~^1:\" off;\n"
                + "    \"~*^0:/wp-admin/admin-ajax\\.php(/|$)\" off;\n"
                + "    \"~*^0:/wp-login\\.php(/|$)\" \"Restricted\";\n"
                + "    \"~*^0:/wp-admin(/|$)\" \"Restricted\";\n"
                + "    \"~*^0:/phpmyadmin(/|$)\" \"Restricted\";\n"
                + "}\n"
                + "map \"$scheme:$uri\" $sentinel_login_lab_example_com_https {\n"
                + "    default 0;\n"
                + "    \"~*^http:/wp-admin/admin-ajax\\.php(/|$)\" 0;\n"
                + "    \"~*^http:/wp-login\\.php(/|$)\" 1;\n"
                + "    \"~*^http:/wp-admin(/|$)\" 1;\n"
                + "    \"~*^http:/phpmyadmin(/|$)\" 1;\n"
                + "}\n", conf);
        // kapalı site http dosyasına girmez
        assertEquals(NginxLoginRenderer.MARKER + "\n", NginxLoginRenderer.httpConf(config(V1, site(false))));
    }

    @Test
    void serverConfAndHtpasswd() {
        assertEquals(NginxLoginRenderer.MARKER + "\n"
                + "if ($sentinel_login_lab_example_com_https) {\n    return 301 https://$server_name$request_uri;\n}\n"
                + "auth_basic $sentinel_login_lab_example_com;\nauth_basic_user_file /x/lab.example.com.htpasswd;\n",
                NginxLoginRenderer.serverConf(site(true), "/x/lab.example.com.htpasswd"));
        assertFalse(NginxLoginRenderer.serverConf(site(false), "/x").contains("auth_basic"));
        assertEquals("admin:" + HASH + "\n", NginxLoginRenderer.htpasswd(site(true)));
    }

    @Test
    void protectedPathMatchingFollowsNginx() {
        Site s = site(true);
        for (String yes : new String[]{"/wp-login.php", "/wp-login.php?action=lostpassword", "/wp-login.php/x", "/WP-LOGIN.PHP",
                "/wp-admin", "/wp-admin/", "/wp-admin/options.php", "/%77p-login.php", "//wp-login.php", "/phpmyadmin/index.php"}) {
            assertTrue(NginxLoginRenderer.isProtected(s, yes), yes);
        }
        // tüm site korunabilir ("/"), admin-ajax yine açık
        Site whole = new Site("lab.example.com", true, List.of("/"), site(true).users(), List.of("127.0.0.1"), 1);
        assertNull(NginxLoginRenderer.validate(config(V1, whole)));
        assertTrue(NginxLoginRenderer.isProtected(whole, "/?page_id=9"));
        assertFalse(NginxLoginRenderer.isProtected(whole, "/wp-admin/admin-ajax.php"));
        assertTrue(NginxLoginRenderer.httpConf(config(V1, whole)).contains("\"~*^0:/\" \"Restricted\";"));
        for (String no : new String[]{"/", "/wp-admin/admin-ajax.php", "/wp-admin/admin-ajax.php?action=x", "/wp-adminer.php",
                "/index.php?redirect=/wp-login.php", "/blog/wp-login.php",
                // nokta parçaları: nginx /index.php'ye çözer (korunmaz); Agent korunan sanıp sahte başlıkla güven vermesin
                "/wp-admin/../index.php", "/wp-admin/%2e%2e/index.php", "/wp-login.php/./x", "/wp-admin/..",
                // nginx '#'ta keser; mutlak URI
                "/wp-admin/..#x", "/wp-admin/.#x", "/wp-admin/admin-ajax.php#x", "/wp-login.php#x",
                "http://lab.example.com/wp-admin/", "wp-admin/",
                // satır sonu / kontrol / ASCII dışı (Java $ ile nginx PCRE farkı)
                "/wp-admin%0d", "/wp-login.php%0d?rest_route=/", "/wp-admin%C2%85", "/wp-admin%E2%80%A8", "/wp-admin%0a"}) {
            assertFalse(NginxLoginRenderer.isProtected(s, no), no);
        }
    }

    // ---------------------------------------------------------------- uygulama (sahte nginx)

    private static Path fakeNginx(Path dir) throws IOException {
        Path script = dir.resolve("nginx");
        Files.writeString(script, "#!/bin/sh\n"
                + "if [ \"$1\" = \"-t\" ]; then echo \"nginx: test\"; exit $(cat " + dir.resolve("t-exit") + "); fi\n"
                + "echo \"$@\" >> " + dir.resolve("calls") + "\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(dir.resolve("t-exit"), "0");
        return script;
    }

    private static LoginProtectionService service(Path root, Path nginx) throws IOException {
        return service(root, nginx, ((java.nio.file.attribute.GroupPrincipal) Files.getAttribute(root, "posix:group")).getName());
    }

    private static LoginProtectionService service(Path root, Path nginx, String group) {
        return new LoginProtectionService(RestClient.create("http://127.0.0.1:9"), true,
                root.resolve("http/sentinel-login.conf").toString(), root.resolve("sentinel").toString(),
                root.resolve("sentinel/{site}.conf").toString(), nginx.toString(),
                root.resolve("vhost/{site}.conf").toString(), root.resolve("logs/{site}.log").toString(), group, "test-key");
    }

    @Test
    void htpasswdIsNotWorldReadableAndGroupIsRequired(@TempDir Path root) throws IOException {
        Path nginx = fakeNginx(root);
        Files.createDirectories(root.resolve("http"));
        assertTrue(service(root, nginx, "").apply(config(V1, site(true))).contains("htpasswd-group"));
        assertFalse(Files.exists(root.resolve("sentinel")), "grup yokken hiçbir şey yazılmaz");
        LoginProtectionService svc = service(root, nginx);
        assertNull(svc.apply(config(V1, site(true))));
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(root.resolve("sentinel/lab.example.com.htpasswd"))));
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(root.resolve("sentinel/lab.example.com.conf"))));
        // olmayan grup → yazma başarısız, geri alınır (fail closed)
        Site changed = new Site("lab.example.com", true, site(true).paths(), List.of(new User("admin2", HASH)), List.of(), 1);
        String error = service(root, nginx, "sentinel-olmayan-grup-xyz").apply(config(V2, changed));
        assertNotNull(error);
        assertTrue(Files.readString(root.resolve("sentinel/lab.example.com.htpasswd")).startsWith("admin:"), "eski htpasswd korundu");
    }

    @Test
    void applyWritesFilesReloadsAndRollsBackOnFailure(@TempDir Path root) throws IOException {
        Path nginx = fakeNginx(root);
        Files.createDirectories(root.resolve("http"));
        LoginProtectionService svc = service(root, nginx);

        assertNull(svc.apply(config(V1, site(true))));
        Path server = root.resolve("sentinel/lab.example.com.conf");
        Path htpasswd = root.resolve("sentinel/lab.example.com.htpasswd");
        assertTrue(Files.readString(server).contains("auth_basic $sentinel_login_lab_example_com;"));
        assertEquals("admin:" + HASH + "\n", Files.readString(htpasswd));
        assertTrue(Files.readString(root.resolve("http/sentinel-login.conf")).contains("geo $sentinel_login_lab_example_com_fixed"));
        assertEquals("-s reload\n", Files.readString(root.resolve("calls")));
        // vhost'ta include yok → koruma devrede değil
        assertEquals(List.of("lab.example.com"), svc.checkIncludes(config(V1, site(true))));

        // aynı ayar: dosya değişmez, reload yok
        assertNull(svc.apply(config(V1, site(true))));
        assertEquals("-s reload\n", Files.readString(root.resolve("calls")));

        // nginx -t başarısız → eski dosyalar geri, reload yok
        Files.writeString(root.resolve("t-exit"), "1");
        Site changed = new Site("lab.example.com", true, List.of("/wp-login.php"), site(true).users(), List.of(), 1);
        String error = svc.apply(config(V2, changed));
        assertNotNull(error);
        assertTrue(error.contains("nginx -t başarısız"));
        assertTrue(Files.readString(root.resolve("http/sentinel-login.conf")).contains("/phpmyadmin"), "eski http dosyası geri kondu");
        assertEquals("-s reload\n", Files.readString(root.resolve("calls")));
        assertEquals(V1, svc.applied().orElseThrow().version());

        // site Manager'dan silindi: server parçası boşalır (include kalabilir), htpasswd silinir
        Files.writeString(root.resolve("t-exit"), "0");
        assertNull(svc.apply(config(V2)));
        assertFalse(Files.readString(server).contains("auth_basic"));
        assertFalse(Files.exists(htpasswd));
    }

    @Test
    void invalidConfigIsNeverWritten(@TempDir Path root) throws IOException {
        Path nginx = fakeNginx(root);
        LoginProtectionService svc = service(root, nginx);
        Site evil = new Site("lab.example.com", true, List.of("/a;}"), site(true).users(), List.of(), 1);
        assertTrue(svc.apply(config(V1, evil)).startsWith("ayar doğrulanamadı"));
        assertFalse(Files.exists(root.resolve("sentinel")));
        assertFalse(Files.exists(root.resolve("calls")));
    }

    @Test
    void includeIsDetected(@TempDir Path root) throws IOException {
        LoginProtectionService svc = service(root, fakeNginx(root));
        Files.createDirectories(root.resolve("vhost"));
        Files.writeString(root.resolve("vhost/lab.example.com.conf"),
                "server {\n    #include " + root.resolve("sentinel/lab.example.com.conf") + ";\n}\n");
        assertEquals(List.of("lab.example.com"), svc.checkIncludes(config(V1, site(true))), "yorum satırı sayılmaz");
        Files.writeString(root.resolve("vhost/lab.example.com.conf"),
                "server {\n    include " + root.resolve("sentinel/lab.example.com.conf") + ";\n}\n");
        assertEquals(List.of(), svc.checkIncludes(config(V1, site(true))));
    }

    @Test
    void aapanelExtensionGlobCountsAsInclude() {
        Path conf = Path.of("/www/server/panel/vhost/nginx/extension/lab.mtmadana.com/sentinel-login.conf");
        assertTrue(LoginProtectionService.includes("include /www/server/panel/vhost/nginx/extension/lab.mtmadana.com/*.conf;", conf));
        assertTrue(LoginProtectionService.includes("include " + conf + ";", conf));
        assertFalse(LoginProtectionService.includes("#include /www/server/panel/vhost/nginx/extension/lab.mtmadana.com/*.conf;", conf));
        assertFalse(LoginProtectionService.includes("include /www/server/panel/vhost/nginx/extension/other.com/*.conf;", conf));
        assertFalse(LoginProtectionService.includes("include enable-php-83.conf;", conf));
    }

    // ---------------------------------------------------------------- doğru giriş

    private static ParsedLine line(String user, String status, String url) {
        return new ParsedLine("nginx-access", "raw", Map.of("sourceIp", "203.0.113.7", "user", user, "status", status, "url", url), null);
    }

    @Test
    void loginSuccessOnlyWhenProtectionIsLive(@TempDir Path root) throws IOException {
        LoginProtectionService svc = service(root, fakeNginx(root));
        Files.createDirectories(root.resolve("http"));
        Files.createDirectories(root.resolve("vhost"));
        String log = root.resolve("logs/lab.example.com.log").toString();
        assertNull(svc.apply(config(V1, site(true))));
        // include yok: 200 sahte başlıkla da alınabilir → güven yok
        assertNull(svc.loginSite(log, line("admin", "200", "/wp-admin/")));

        Files.writeString(root.resolve("vhost/lab.example.com.conf"), "include " + root.resolve("sentinel/lab.example.com.conf") + ";\n");
        assertNull(svc.apply(config(V2, site(true))));
        assertEquals("lab.example.com", svc.loginSite(log, line("admin", "200", "/wp-admin/")));
        assertNull(svc.loginSite(log, line("admin", "302", "/wp-login.php")), "3xx parola kontrolünden önce de üretilebilir");
        assertEquals("lab.example.com", svc.loginSite(log, line("admin", "200", "/wp-login.php")));
        assertNull(svc.loginSite(log, line("admin", "200", "/wp-admin/../index.php")), "nokta parçalı yol");
        assertNull(svc.loginSite(log, line("admin", "401", "/wp-login.php")), "yanlış parola");
        assertNull(svc.loginSite(log, line("-", "200", "/wp-admin/")), "kullanıcı yok");
        assertNull(svc.loginSite(log, line("admin", "200", "/")), "korunmayan yol");
        assertNull(svc.loginSite(log, line("admin", "200", "/wp-admin/admin-ajax.php")), "admin-ajax korunmaz");
        assertNull(svc.loginSite(root.resolve("logs/other.example.com.log").toString(), line("admin", "200", "/wp-admin/")),
                "başka sitenin log'u");
    }

    // ---------------------------------------------------------------- maskeleme

    @Test
    void userIsMaskedInAgentOutput() {
        assertEquals("203.0.113.7 - s*** [26/Dec/2026:20:14:12 +0000] \"GET / HTTP/2.0\" 401 172 \"\" \"x\"",
                UserMasking.maskRawLine("203.0.113.7 - skks [26/Dec/2026:20:14:12 +0000] \"GET / HTTP/2.0\" 401 172 \"\" \"x\""));
        assertEquals("-", UserMasking.maskUser("-"));
    }
}
