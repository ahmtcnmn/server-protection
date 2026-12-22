package com.ahmtcnmn.manager.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.context.request.async.DeferredResult;

import com.ahmtcnmn.manager.dto.Decision.DtoAgentDecision;
import com.ahmtcnmn.manager.dto.Decision.DtoDecisionStream;
import com.ahmtcnmn.manager.model.Agent;

/** Decision stream long-polling: bekleme, uyanma ve kaçan değişiklik yarışı (Spring ve veritabanı olmadan). */
@ExtendWith(MockitoExtension.class)
class DecisionStreamNotifierTest {

    @Mock
    DecisionService decisionService;

    private DecisionStreamNotifier notifier;
    private Agent agent;

    private static final DtoDecisionStream EMPTY = new DtoDecisionStream(10, List.of(), List.of());
    private static final DtoDecisionStream BAN = new DtoDecisionStream(11,
            List.of(new DtoAgentDecision(7L, "203.0.113.7", "GLOBAL", Instant.parse("2026-12-22T15:00:00Z"))), List.of());

    @BeforeEach
    void setUp() {
        notifier = new DecisionStreamNotifier(decisionService);
        agent = new Agent();
        agent.setId(1L);
    }

    @Test
    void existingChangeIsReturnedWithoutWaiting() {
        // Kayıttan sonra yapılan ilk bakış değişikliği bulur: commit, istek ile kayıt arasına düşse de kaçmaz
        when(decisionService.stream(agent, 10, false)).thenReturn(BAN);
        DeferredResult<DtoDecisionStream> r = notifier.await(agent, 10, 25);
        assertSame(BAN, r.getResult());
        assertEquals(0, notifier.waiting());
    }

    @Test
    void requestWaitsWhenThereIsNoChange() {
        when(decisionService.stream(agent, 10, false)).thenReturn(EMPTY);
        DeferredResult<DtoDecisionStream> r = notifier.await(agent, 10, 25);
        assertFalse(r.hasResult());
        assertEquals(1, notifier.waiting());
    }

    @Test
    void newChangeWakesTheWaitingRequest() {
        when(decisionService.stream(agent, 10, false)).thenReturn(EMPTY, BAN);
        DeferredResult<DtoDecisionStream> r = notifier.await(agent, 10, 25);
        notifier.wakeAll();
        assertSame(BAN, r.getResult());
        assertEquals(0, notifier.waiting());
    }

    @Test
    void changeForAnotherAgentKeepsTheRequestWaiting() {
        // stream() başka Agent'a hedefli kararı bu Agent'a göndermez: added/deleted boş, imleç ilerlemiş
        when(decisionService.stream(agent, 10, false)).thenReturn(EMPTY, new DtoDecisionStream(12, List.of(), List.of()));
        DeferredResult<DtoDecisionStream> r = notifier.await(agent, 10, 25);
        notifier.wakeAll();
        assertFalse(r.hasResult());
        assertEquals(1, notifier.waiting());
    }

    @Test
    void completedRequestIsNotQueriedAgain() {
        when(decisionService.stream(agent, 10, false)).thenReturn(EMPTY);
        DeferredResult<DtoDecisionStream> r = notifier.await(agent, 10, 25);
        r.setResult(EMPTY);   // ör. zaman aşımı yanıtı verildi
        notifier.wakeAll();
        assertEquals(0, notifier.waiting());
        verify(decisionService).stream(agent, 10, false);   // yalnız ilk bakış
    }

    @Test
    void waitIsClampedToOneToTwentyFiveSeconds() {
        assertEquals(DecisionStreamNotifier.MAX_WAIT_SECONDS, DecisionStreamNotifier.clampWait(3600));
        assertEquals(1, DecisionStreamNotifier.clampWait(-5));
        assertEquals(10, DecisionStreamNotifier.clampWait(10));
    }

    @Test
    void noWaitersMeansNoQueryOnChange() {
        notifier.onChange(new DecisionChangedEvent(11L));
        verify(decisionService, never()).stream(eq(agent), anyLong(), eq(false));
        assertEquals(0, notifier.waiting());
    }
}
