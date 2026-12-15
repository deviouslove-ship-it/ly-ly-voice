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

    @Test public void fiveMinutesCountsFromAddressNotAudioOrReconnection() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(1000);
        gate.openTurn(1000);
        gate.recorded(3000, true);
        gate.closeTurn();
        assertEquals(1, gate.remaining(300999));
        assertEquals(0, gate.remaining(301000));
        assertFalse(gate.openTurn(301000));
        gate.address(301001);
        assertTrue(gate.openTurn(301001));
        assertEquals(300000, gate.remaining(301001));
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
        assertFalse(gate.openAfterGreeting(8100, true));
        assertTrue(gate.openAfterGreeting(8400, false));
        assertFalse(gate.shouldCloseTurn(14399));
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
        gate.awaitGreeting(300900);
        gate.finishGreeting();
        assertFalse(gate.openAfterGreeting(301000, false));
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
