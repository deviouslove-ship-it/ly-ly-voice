package com.beibei.voice;

import org.junit.Test;
import static org.junit.Assert.*;

public class WakeTurnGateTest {
    @Test public void microphoneDefaultsClosedWithoutAddress() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.recorded(20, true);
        assertFalse(gate.isOpen());
        assertFalse(gate.openTurn(40));
        assertEquals(0, gate.remaining(100));
    }

    @Test public void noSpeechClosesWindowAndOnlyFlushesOnce() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        assertTrue(gate.openTurn(1000));
        gate.recorded(1020, false);
        assertFalse(gate.shouldCloseTurn(6999));
        assertTrue(gate.shouldCloseTurn(7000));
        assertTrue(gate.closeTurn());
        assertFalse(gate.closeTurn());
        assertFalse(gate.isOpen());
    }

    @Test public void silenceAfterSpeechClosesTheAddressedTurn() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.openTurn(1000);
        gate.recorded(2000, true);
        gate.recorded(3099, false);
        assertFalse(gate.shouldCloseTurn(3099));
        assertTrue(gate.shouldCloseTurn(3100));
        assertTrue(gate.closeTurn());
        assertFalse(gate.isOpen());
    }

    @Test public void threeMinutesCountsFromConfirmedActivityNotAudioOrReconnection() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.openTurn(1000);
        gate.recorded(3000, true);
        gate.closeTurn();
        assertEquals(1, gate.remaining(180999));
        assertEquals(0, gate.remaining(181000));
        assertFalse(gate.openTurn(181000));
        gate.address(181001);
        assertTrue(gate.openTurn(181001));
        assertEquals(180000, gate.remaining(181001));
    }

    @Test public void realSpeechRenewsButNoiseAndReopeningDoNot() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        assertTrue(gate.openTurn(1000));
        assertTrue(gate.confirmUserSpeech(2000, "Ừ"));
        assertEquals(180000, gate.remaining(2000));
        assertTrue(gate.openTurn(180000));
        gate.recorded(180010, true); // raw input is not confirmation
        assertFalse(gate.confirmUserSpeech(180020, "…"));
        assertEquals(1, gate.remaining(181999));
        assertFalse(gate.confirmUserSpeech(182000, "Lời đến muộn"));
        assertFalse(gate.openTurn(182000));
        gate.address(182001);
        assertTrue(gate.openTurn(182001));
    }

    @Test public void longOrNoisyUtteranceCannotKeepMicOpenForever() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.openTurn(1000);
        gate.recorded(20900, true);
        assertFalse(gate.shouldCloseTurn(20999));
        assertTrue(gate.shouldCloseTurn(21000));
        gate.reset();
        assertEquals(0, gate.remaining(21000));
        assertFalse(gate.isOpen());
    }
    @Test public void dạDoesNotConsumeTheWindowForTheFirstRequest() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.awaitGreeting(1200);
        assertFalse(gate.isOpen());
        assertFalse(gate.openAfterGreeting(8000, false));
        gate.finishGreeting();
        assertTrue(gate.openAfterGreeting(8100, true));
        assertFalse(gate.shouldCloseTurn(14099));
        gate.recorded(9000, true);
        assertTrue(gate.shouldCloseTurn(10100));
        assertTrue(gate.closeTurn());
        assertFalse(gate.openAfterGreeting(10200, false));
    }

    @Test public void noGreetingPlaybackCanFallBackButCannotReopenSleepingSession() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.awaitGreeting(2000);
        assertFalse(gate.openAfterGreeting(11999, false));
        assertTrue(gate.openAfterGreeting(12000, false));
        gate.awaitGreeting(180900);
        gate.finishGreeting();
        assertFalse(gate.openAfterGreeting(181000, false));
        assertFalse(gate.isOpen());
    }

    @Test public void bufferedSpeechBackdatesTrailingSilenceAndCustomLimitsApply() {
        WakeTurnGate gate = new WakeTurnGate(1800, 4500);
        gate.address(1000);
        gate.awaitGreeting(1000);
        assertFalse(gate.openAfterGreeting(5499, false));
        assertTrue(gate.openAfterGreeting(5500, false));

        gate.recordedBufferedSpeech(6000, 1200);
        assertFalse(gate.shouldCloseTurn(6599));
        assertTrue(gate.shouldCloseTurn(6600));
    }
}
