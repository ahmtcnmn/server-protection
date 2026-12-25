package com.ahmtcnmn.engine.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.ahmtcnmn.engine.spec.ActionSpec;

/** ThresholdCounter, BanSimulator ve IpList: canlı Manager ile Replay'in ortak karar kuralları (Madde 9). */
class ScenarioTest {

    private static final Instant T0 = Instant.parse("2026-12-24T12:00:00Z");
    private static final ActionSpec ONE = new ActionSpec(ActionSpec.Mode.BLOCK, 1, Duration.ofSeconds(60));
    private static final ActionSpec THREE = new ActionSpec(ActionSpec.Mode.BLOCK, 3, Duration.ofSeconds(60));
    private static final ActionSpec MONITOR = new ActionSpec(ActionSpec.Mode.MONITOR, 1, Duration.ofSeconds(60));

    private static Instant t(int seconds) {
        return T0.plusSeconds(seconds);
    }

    // ---- ThresholdCounter

    @Test
    void thresholdOneTriggersImmediately() {
        Optional<ThresholdCounter.Hit> hit = new ThresholdCounter().record("sqli-strong", "1.2.3.4", ONE, t(0));
        assertTrue(hit.isPresent());
        assertEquals(1, hit.get().count());
        assertEquals(t(-60), hit.get().windowStart());
    }

    @Test
    void thresholdThreeNeedsThreeEventsInWindow() {
        ThresholdCounter c = new ThresholdCounter();
        assertFalse(c.record("sqli-comment", "1.2.3.4", THREE, t(0)).isPresent());
        assertFalse(c.record("sqli-comment", "1.2.3.4", THREE, t(10)).isPresent());
        Optional<ThresholdCounter.Hit> hit = c.record("sqli-comment", "1.2.3.4", THREE, t(20));
        assertTrue(hit.isPresent());
        assertEquals(3, hit.get().count());
        assertEquals(t(0), hit.get().firstAt());
    }

    @Test
    void windowIsInclusiveAtBothEnds() {
        ThresholdCounter c = new ThresholdCounter();
        c.record("r", "1.2.3.4", THREE, t(0));
        c.record("r", "1.2.3.4", THREE, t(30));
        // t(60) - 60 sn = t(0): ilk olay tam pencere başında, Manager'daki BETWEEN gibi dahil
        assertTrue(c.record("r", "1.2.3.4", THREE, t(60)).isPresent());
    }

    @Test
    void eventsOutsideWindowDoNotCount() {
        ThresholdCounter c = new ThresholdCounter();
        c.record("r", "1.2.3.4", THREE, t(0));
        c.record("r", "1.2.3.4", THREE, t(30));
        assertFalse(c.record("r", "1.2.3.4", THREE, t(61)).isPresent(), "t(0) pencereden çıktı, sayı 2");
    }

    @Test
    void countsAreSeparatePerRuleAndIp() {
        ThresholdCounter c = new ThresholdCounter();
        c.record("a", "1.2.3.4", THREE, t(0));
        c.record("b", "1.2.3.4", THREE, t(1));
        c.record("a", "5.6.7.8", THREE, t(2));
        assertFalse(c.record("a", "1.2.3.4", THREE, t(3)).isPresent());
        assertTrue(c.record("a", "1.2.3.4", THREE, t(4)).isPresent());
    }

    @Test
    void monitorUnknownRuleAndMissingIpNeverTrigger() {
        ThresholdCounter c = new ThresholdCounter();
        assertFalse(c.record("r", "1.2.3.4", MONITOR, t(0)).isPresent());
        assertFalse(c.record("r", "1.2.3.4", null, t(0)).isPresent(), "Manager'ın tanımadığı kural");
        assertFalse(c.record(null, "1.2.3.4", ONE, t(0)).isPresent(), "IP_BLOCKED gibi kuralsız olay");
        assertFalse(c.record("r", "unknown", ONE, t(0)).isPresent());
        assertFalse(c.record("r", null, ONE, t(0)).isPresent());
    }

    @Test
    void keysAreBoundedSoFakeIpsCannotExhaustMemory() {
        ThresholdCounter c = new ThresholdCounter(100);
        for (int i = 0; i < 1000; i++) {
            c.record("r", "10.0." + (i / 250) + "." + (i % 250), THREE, t(i));
        }
        assertEquals(100, c.size());
    }

    @Test
    void purgeRemovesIdleKeys() {
        ThresholdCounter c = new ThresholdCounter();
        c.record("r", "1.2.3.4", THREE, t(0));
        c.record("r", "5.6.7.8", THREE, t(100));
        c.purgeOlderThan(t(50));
        assertEquals(1, c.size());
    }

    // ---- BanSimulator (DecisionService.raiseScenario'nun aynası)

    private static ThresholdCounter.Hit hit(String ip) {
        return new ThresholdCounter.Hit("sqli-strong", ip, 1, T0, T0, false);
    }

    @Test
    void banLastsForBanDurationAndBlocksLaterRequests() {
        BanSimulator s = new BanSimulator(Duration.ofMinutes(5), ip -> false);
        assertTrue(s.onHit(hit("1.2.3.4"), t(0)).isPresent());
        assertTrue(s.blocks("1.2.3.4", t(299)));
        assertFalse(s.blocks("1.2.3.4", t(300)), "süre dolunca engel kalkar");
        assertFalse(s.blocks("5.6.7.8", t(10)));
        assertEquals(1, s.bans().get(0).blockedAfter());
    }

    @Test
    void activeBanIsNotDuplicatedOrExtended() {
        BanSimulator s = new BanSimulator(Duration.ofMinutes(5), ip -> false);
        s.onHit(hit("1.2.3.4"), t(0));
        assertFalse(s.onHit(hit("1.2.3.4"), t(60)).isPresent(), "Manager: aktif ban varken yeni alert/karar yok");
        assertEquals(t(300), s.bans().get(0).until(), "süre uzamaz");
        assertTrue(s.onHit(hit("1.2.3.4"), t(300)).isPresent(), "süre dolunca yeni ban");
        assertEquals(2, s.bans().size());
    }

    @Test
    void allowlistedIpIsNeverBanned() {
        BanSimulator s = new BanSimulator(Duration.ofMinutes(5), IpList.parse("10.0.0.0/8,::1"));
        assertFalse(s.onHit(hit("10.1.2.3"), t(0)).isPresent());
        assertFalse(s.onHit(hit("::1"), t(0)).isPresent());
        assertEquals(2, s.allowlistedHits());
        assertTrue(s.bans().isEmpty());
    }

    // ---- simulate modu (Madde 8)

    private static final ActionSpec SIM_TWO = new ActionSpec(ActionSpec.Mode.SIMULATE, 2, Duration.ofSeconds(60));

    @Test
    void simulateRulesAreCountedAndMarked() {
        ThresholdCounter c = new ThresholdCounter();
        assertFalse(c.record("new-rule", "1.2.3.4", SIM_TWO, t(0)).isPresent());
        Optional<ThresholdCounter.Hit> hit = c.record("new-rule", "1.2.3.4", SIM_TWO, t(5));
        assertTrue(hit.isPresent());
        assertTrue(hit.get().simulated());
        assertFalse(new ThresholdCounter().record("r", "1.2.3.4", ONE, t(0)).get().simulated());
    }

    @Test
    void simulatedBanNeitherBlocksRequestsNorPreventsRealBan() {
        BanSimulator s = new BanSimulator(Duration.ofMinutes(5), ip -> false);
        ThresholdCounter.Hit sim = new ThresholdCounter.Hit("new-rule", "1.2.3.4", 2, T0, T0, true);
        assertTrue(s.onHit(sim, t(0)).get().simulated());
        assertFalse(s.blocks("1.2.3.4", t(10)), "simüle ban isteği engellemez");
        assertFalse(s.onHit(sim, t(20)).isPresent(), "simüle ban süresince tekrar açılmaz");
        assertTrue(s.onHit(hit("1.2.3.4"), t(30)).isPresent(), "gerçek kural yine banlar");
        assertTrue(s.blocks("1.2.3.4", t(40)));
        assertEquals(2, s.bans().size());
    }

    // ---- IpList

    @Test
    void ipListMatchesIpsAndCidrs() {
        IpList l = IpList.parse("127.0.0.1, 10.0.0.0/8, 192.168.1.128/25, 2001:db8::/32");
        assertTrue(l.test("127.0.0.1"));
        assertTrue(l.test("10.200.3.4"));
        assertTrue(l.test("192.168.1.200"));
        assertFalse(l.test("192.168.1.100"));
        assertTrue(l.test("2001:db8::7"));
        assertFalse(l.test("2001:db9::7"));
        assertFalse(l.test("11.0.0.1"));
    }

    @Test
    void ipListNeverResolvesHostnames() {
        IpList l = IpList.parse("127.0.0.1");
        assertFalse(l.test("localhost"));
        assertFalse(l.test("beef"), "hex harfli kelime DNS'e gitmemeli");
        assertFalse(l.test(null));
        assertThrows(IllegalArgumentException.class, () -> IpList.parse("example.com"));
        assertThrows(IllegalArgumentException.class, () -> IpList.parse("10.0.0.0/33"));
    }
}
