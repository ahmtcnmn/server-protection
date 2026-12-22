package com.ahmtcnmn.agent.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Decision stream long-polling: Manager'a ulaşılamazken geri çekilme süreleri (Spring ve ağ olmadan). */
class DecisionStreamTaskTest {

    @Test
    void firstFailureWaitsOneSecond() {
        assertEquals(1000, DecisionStreamTask.nextBackoff(0));
    }

    @Test
    void backoffDoublesAfterEachFailure() {
        assertEquals(2000, DecisionStreamTask.nextBackoff(1000));
        assertEquals(16_000, DecisionStreamTask.nextBackoff(8000));
    }

    @Test
    void backoffNeverExceedsThirtySeconds() {
        assertEquals(DecisionStreamTask.MAX_BACKOFF_MS, DecisionStreamTask.nextBackoff(16_000));
        assertEquals(DecisionStreamTask.MAX_BACKOFF_MS, DecisionStreamTask.nextBackoff(DecisionStreamTask.MAX_BACKOFF_MS));
    }
}
