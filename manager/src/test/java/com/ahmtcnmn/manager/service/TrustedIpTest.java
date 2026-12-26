package com.ahmtcnmn.manager.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.engine.spec.ActionSpec.Mode;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.model.Events;
import com.ahmtcnmn.manager.model.TrustedIp;
import com.ahmtcnmn.manager.repository.EventsRepository;
import com.ahmtcnmn.manager.repository.TrustedIpRepository;
import com.ahmtcnmn.manager.service.LoginProtection.LoginSettingsCache;
import com.ahmtcnmn.manager.service.Rules.RuleService;

/** Madde 18b kısmi güven: yalnız skipTrusted kurallar güvenilir IP'yi banlamaz (Spring ve veritabanı olmadan). */
@ExtendWith(MockitoExtension.class)
class TrustedIpTest {

    @Mock DecisionService decisionService;
    @Mock EventsRepository eventsRepository;
    @Mock RuleService ruleService;
    @Mock TrustedIpCache trustedIpCache;
    @Mock TrustedIpRepository trustedIpRepository;
    @Mock LoginSettingsCache loginSettings;

    @InjectMocks EventService eventService;

    private static final ActionSpec SOFT = new ActionSpec(Mode.BLOCK, 3, Duration.ofMinutes(10), true);
    private static final ActionSpec STRONG = new ActionSpec(Mode.BLOCK, 1, Duration.ofSeconds(60));

    @BeforeEach
    void ruleThresholds() {
        // deneme hakkı ayarı bu testin konusu değil: kuralın kendi eşiği
        lenient().when(loginSettings.thresholdFor(anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(1));
    }

    private void events(String rule, String ip, int n) {
        Instant t = Instant.parse("2026-12-26T20:00:00Z");
        for (int i = 0; i < n; i++) {
            Events e = new Events();
            e.setRule(rule);
            e.setSourceIp(ip);
            e.setTimestamp(t.plusSeconds(i));
            eventService.checkThreatThreshold(e);
        }
    }

    @Test
    void trustedIpIsNotBannedBySoftRule() {
        when(ruleService.action("login-bruteforce")).thenReturn(Optional.of(SOFT));
        when(trustedIpCache.isTrusted(eq("203.0.113.7"), any())).thenReturn(true);
        events("login-bruteforce", "203.0.113.7", 3);
        verify(decisionService, never()).raiseScenario(anyString(), any(), anyString(), anyString(), any(), anyLong(), anyBoolean());
    }

    @Test
    void untrustedIpIsBannedBySoftRule() {
        when(ruleService.action("login-bruteforce")).thenReturn(Optional.of(SOFT));
        when(trustedIpCache.isTrusted(eq("203.0.113.8"), any())).thenReturn(false);
        events("login-bruteforce", "203.0.113.8", 3);
        verify(decisionService, times(1)).raiseScenario(eq("rule:login-bruteforce"), any(), eq("203.0.113.8"),
                eq("login-bruteforce"), any(), eq(3L), eq(false));
    }

    @Test
    void trustedIpIsStillBannedByStrongRule() {
        when(ruleService.action("sqli-strong")).thenReturn(Optional.of(STRONG));
        events("sqli-strong", "203.0.113.7", 1);
        verify(decisionService).raiseScenario(eq("rule:sqli-strong"), any(), eq("203.0.113.7"), eq("sqli-strong"), any(),
                eq(1L), eq(false));
        // güven listesine hiç bakılmaz
        verify(trustedIpCache, never()).isTrusted(anyString(), any());
    }

    // ---------------------------------------------------------------- TrustedIpService

    @Test
    void onlySingleIpCanBeTrusted() {
        assertEquals("203.0.113.7", TrustedIpService.validateSingleIp(" 203.0.113.7 "));
        assertEquals("2001:db8::7", TrustedIpService.validateSingleIp("2001:db8::7"));
        assertTrue(assertThrows(ValidationException.class, () -> TrustedIpService.validateSingleIp("203.0.113.0/24"))
                .getMessage() != null);
        assertThrows(ValidationException.class, () -> TrustedIpService.validateSingleIp("abc"));
    }

    @Test
    void trustExtendsButNeverShortensAndIsCapped() {
        TrustedIpService service = new TrustedIpService(trustedIpRepository, trustedIpCache);
        TrustedIp existing = new TrustedIp();
        existing.setId(5L);
        existing.setIp("203.0.113.7");
        existing.setExpiresAt(Instant.now().plus(Duration.ofDays(6)));
        when(trustedIpRepository.findByIp("203.0.113.7")).thenReturn(Optional.of(existing));

        TrustedIp t = service.trust("203.0.113.7", Duration.ofHours(1), TrustedIp.Source.LOGIN, null, "agent");
        assertTrue(t.getExpiresAt().isAfter(Instant.now().plus(Duration.ofDays(5))), "1 saatlik yeni güven 6 günlüğü kısaltmaz");
        verify(trustedIpCache).refresh();

        assertThrows(ValidationException.class,
                () -> service.trust("203.0.113.7", Duration.ofDays(8), TrustedIp.Source.MANUAL, null, "admin"));
        assertThrows(ValidationException.class,
                () -> service.trust("203.0.113.7", Duration.ZERO, TrustedIp.Source.MANUAL, null, "admin"));
    }

    @Test
    void cacheIgnoresExpiredEntries() {
        TrustedIpCache cache = new TrustedIpCache(trustedIpRepository);
        Instant now = Instant.parse("2026-12-26T20:00:00Z");
        TrustedIp live = new TrustedIp();
        live.setIp("203.0.113.7");
        live.setExpiresAt(now.plusSeconds(60));
        TrustedIp old = new TrustedIp();
        old.setIp("203.0.113.8");
        old.setExpiresAt(now.minusSeconds(1));
        when(trustedIpRepository.findAll()).thenReturn(List.of(live, old));
        cache.refresh();
        assertTrue(cache.isTrusted("203.0.113.7", now));
        assertFalse(cache.isTrusted("203.0.113.8", now));
        assertFalse(cache.isTrusted("203.0.113.9", now));
        assertFalse(cache.isTrusted(null, now));
    }
}
