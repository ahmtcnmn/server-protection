package com.ahmtcnmn.manager.service.LoginProtection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.ActionSpec.Mode;
import com.ahmtcnmn.manager.Libs.LogMasking;
import com.ahmtcnmn.manager.Libs.Sha512Crypt;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.model.Events;
import com.ahmtcnmn.manager.model.LoginSettings;
import com.ahmtcnmn.manager.model.LoginSite;
import com.ahmtcnmn.manager.repository.EventsRepository;
import com.ahmtcnmn.manager.repository.LoginSettingsRepository;
import com.ahmtcnmn.manager.service.DecisionService;
import com.ahmtcnmn.manager.service.EventService;
import com.ahmtcnmn.manager.service.TrustedIpCache;
import com.ahmtcnmn.manager.service.Rules.RuleService;

/** Madde 18c: parola hash'i, alan doğrulaması (nginx'e girecek), kullanıcı adı maskeleme, global deneme hakkı. */
@ExtendWith(MockitoExtension.class)
class LoginProtectionTest {

    @Mock LoginSettingsRepository settingsRepository;
    @Mock DecisionService decisionService;
    @Mock EventsRepository eventsRepository;
    @Mock RuleService ruleService;
    @Mock TrustedIpCache trustedIpCache;

    // ---------------------------------------------------------------- SHA-512 crypt

    @Test
    void sha512CryptMatchesOpensslAndGlibc() {
        // beklenen değerler: openssl passwd -6 -salt <tuz> <parola> (glibc crypt() ile aynı algoritma)
        assertEquals("$6$saltstring$svn8UoSVapNtMuq1ukKS4tPQd8iKwSMHWjl/O817G3uBnIFNjnQJuesI68u4OTLiBFdcbYEdFCoEOfaS35inz1",
                Sha512Crypt.hash("Hello world!", "saltstring"));
        assertEquals("$6$abcdefgh12345678$iIgzzd8cohatrKA6PgycksCfE2FoX3R7hAr2pspLirqyJkdujvLTomRLl/Rie0jd2CoUaeyQ/rWzPt5rYm7iI/",
                Sha512Crypt.hash("a", "abcdefgh12345678"));
        // 64 bayttan uzun parola, 16 karakterden uzun tuz (16'da kesilir)
        char[] p80 = new char[80];
        Arrays.fill(p80, 'p');
        assertEquals("$6$0123456789abcdef$GOy0mF0fpohdsNEqor9lzCXPhKWI6CeIjO.Dd7scx0jLCXJHqSC1OzehApg.FktTiCdBijtRI1iJrW7we8h.v1",
                Sha512Crypt.hash(new String(p80), "0123456789abcdef0123"));
        // UTF-8 parola
        assertEquals("$6$Zz09./ab$iCIoBx7xjR02UJ6oTTnD.RJApzr40qnKpo35Al5V7kQzEahaaFz0XX.kmE3JxCRUvFs5MWS3G8lH8u7tD6pB20",
                Sha512Crypt.hash("şifreğüç", "Zz09./ab"));
    }

    @Test
    void randomSaltAndFormat() {
        String a = Sha512Crypt.hash("correct horse battery");
        String b = Sha512Crypt.hash("correct horse battery");
        assertNotEquals(a, b, "her hash'te farklı tuz");
        assertTrue(Sha512Crypt.isValidHash(a));
        assertFalse(Sha512Crypt.isValidHash("$6$x$kısa"));
        assertFalse(Sha512Crypt.isValidHash("$2y$10$abc"));
        assertFalse(Sha512Crypt.isValidHash(a + "\nadmin:$6$x"), "satır sonu ile ikinci kullanıcı enjekte edilemez");
    }

    // ---------------------------------------------------------------- doğrulama

    @Test
    void serverNameValidation() {
        assertEquals("lab.example.com", LoginProtectionService.validateServerName(" Lab.Example.com. "));
        for (String bad : new String[]{"localhost", "lab example.com", "lab.example.com;", "*.example.com", "-a.example.com",
                "lab.example.com\nserver", "a..b.com", ""}) {
            assertThrows(ValidationException.class, () -> LoginProtectionService.validateServerName(bad), bad);
        }
    }

    @Test
    void pathValidation() {
        assertEquals(List.of("/phpmyadmin/", "/admin"), LoginProtectionService.validatePaths(List.of(" /phpmyadmin/ ", "/admin", "", "/admin")));
        for (String bad : new String[]{"admin", "/a b", "/a;deny all", "/x{", "/$uri", "/../etc", "//x", "/a\"b", "/a\nb",
                "/wp-admin/admin-ajax.php"}) {
            assertThrows(ValidationException.class, () -> LoginProtectionService.validatePaths(List.of(bad)), bad);
        }
    }

    @Test
    void usernameValidation() {
        assertEquals("admin", LoginProtectionService.validateUsername(" admin "));
        assertEquals("ahmet.can@site", LoginProtectionService.validateUsername("ahmet.can@site"));
        for (String bad : new String[]{"-", "-admin", "a b", "a:b", "", "x".repeat(33), "şule", "a\nb"}) {
            assertThrows(ValidationException.class, () -> LoginProtectionService.validateUsername(bad), bad);
        }
    }

    @Test
    void passwordValidation() {
        assertEquals("ten chars!", LoginProtectionService.validatePassword("ten chars!"));
        assertThrows(ValidationException.class, () -> LoginProtectionService.validatePassword("short"));
        assertThrows(ValidationException.class, () -> LoginProtectionService.validatePassword("x".repeat(129)));
        assertThrows(ValidationException.class, () -> LoginProtectionService.validatePassword("newline\nhere!"));
    }

    @Test
    void protectedPathsCombineTemplateAndExtra() {
        LoginSite s = new LoginSite();
        s.setWordpressTemplate(true);
        s.setExtraPaths("/phpmyadmin/\n/wp-login.php");
        assertEquals(List.of("/wp-login.php", "/wp-admin/", "/phpmyadmin/"), LoginProtectionService.protectedPaths(s));
        s.setWordpressTemplate(false);
        assertEquals(List.of("/phpmyadmin/", "/wp-login.php"), LoginProtectionService.protectedPaths(s));
    }

    @Test
    void agentConfigVersionIsDeterministic() {
        var site = new com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig.Site("lab.example.com", true,
                List.of("/wp-login.php"), List.of(new com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig.User("admin", "$6$a$b")),
                List.of("198.51.100.7"), 1);
        String v = LoginProtectionService.version(List.of(site));
        assertEquals(64, v.length());
        assertEquals(v, LoginProtectionService.version(List.of(site)));
        var changed = new com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig.Site("lab.example.com", true,
                List.of("/wp-login.php"), List.of(new com.ahmtcnmn.manager.dto.LoginProtection.DtoAgentLoginConfig.User("admin", "$6$a$c")),
                List.of("198.51.100.7"), 1);
        assertNotEquals(v, LoginProtectionService.version(List.of(changed)), "parola değişince sürüm değişir (Agent yeniden yazar)");
        assertNotEquals(v, LoginProtectionService.version(List.of()));
    }

    // ---------------------------------------------------------------- maskeleme

    @Test
    void usernameIsMaskedInEvents() {
        assertEquals("a***", LogMasking.maskUser("admin"));
        assertEquals("ş***", LogMasking.maskUser("şifre123"));
        assertEquals("-", LogMasking.maskUser("-"));
        assertEquals("", LogMasking.maskUser(""));
        assertEquals("203.0.113.7 - M*** [26/Dec/2026:10:00:00 +0000] \"GET / HTTP/2.0\" 401 172 \"-\" \"x\"",
                LogMasking.maskRawLine("203.0.113.7 - MyS3cretPass [26/Dec/2026:10:00:00 +0000] \"GET / HTTP/2.0\" 401 172 \"-\" \"x\""));
        assertEquals("203.0.113.7 - a*** [26/Dec/2026:10:00:00 +0000] \"GET / HTTP/2.0\" 401 1 \"\" \"x\" \"\"",
                LogMasking.maskRawLine("203.0.113.7 - a b [26/Dec/2026:10:00:00 +0000] \"GET / HTTP/2.0\" 401 1 \"\" \"x\" \"\""));
        String noUser = "203.0.113.7 - - [26/Dec/2026:10:00:00 +0000] \"GET / HTTP/2.0\" 200 1 \"-\" \"x\"";
        assertEquals(noUser, LogMasking.maskRawLine(noUser));
        String other = "2026-11-03T14:00:00Z 12 [Note] Access denied for user 'root'";
        assertEquals(other, LogMasking.maskRawLine(other));
    }

    // ---------------------------------------------------------------- global deneme hakkı

    @Test
    void maxAttemptsDefaultsToThreeAndOnlyAppliesToLoginRule() {
        LoginSettingsCache cache = new LoginSettingsCache(settingsRepository);
        when(settingsRepository.findById(LoginSettings.ID)).thenReturn(Optional.empty());
        cache.load();
        assertEquals(3, cache.maxAttempts());
        assertEquals(3, cache.thresholdFor("login-bruteforce", 99));
        assertEquals(2, cache.thresholdFor("scan-sensitive-files", 2));
    }

    @Test
    void panelAttemptsOverrideRuleThreshold() {
        LoginSettingsCache cache = new LoginSettingsCache(settingsRepository);
        when(settingsRepository.findById(LoginSettings.ID)).thenReturn(Optional.empty());
        cache.update(5);
        EventService events = new EventService(decisionService, eventsRepository, ruleService, trustedIpCache, cache);
        when(ruleService.action("login-bruteforce")).thenReturn(Optional.of(new ActionSpec(Mode.BLOCK, 3, Duration.ofMinutes(10), true)));
        Instant t = Instant.parse("2026-12-26T20:00:00Z");
        for (int i = 0; i < 4; i++) events.checkThreatThreshold(event(t.plusSeconds(i)));
        verify(decisionService, never()).raiseScenario(anyString(), any(), anyString(), anyString(), any(), anyLong(), anyBoolean());
        events.checkThreatThreshold(event(t.plusSeconds(4)));
        verify(decisionService, times(1)).raiseScenario(eq("rule:login-bruteforce"), any(), eq("203.0.113.9"),
                eq("login-bruteforce"), any(), eq(5L), eq(false));
    }

    private static Events event(Instant at) {
        Events e = new Events();
        e.setRule("login-bruteforce");
        e.setSourceIp("203.0.113.9");
        e.setTimestamp(at);
        return e;
    }
}
