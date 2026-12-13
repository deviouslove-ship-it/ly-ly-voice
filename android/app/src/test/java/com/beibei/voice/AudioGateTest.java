package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioGateTest {
    @Test
    public void echoIsSilentUntilTheUserActuallyCutsIn() {
        double gate = AudioGate.noiseGate(100);
        assertTrue(AudioGate.echoCut(gate, 800) >= AudioGate.MODEL_ECHO_FLOOR);
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 400, 800, gate));
        // 1200–2000 là vọng loa M21, không phải người chen. Bản cũ từng gửi lên Gemini.
        assertTrue(AudioGate.replaceWithSilence(true, false, 1, 1200, 800, gate));
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 2000, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 1, 4000, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 0, 8000, 800, gate));
    }

    @Test
    public void greetingIsNotFlushedByAnEarlyInterrupt() {
        long start = 1_000_000L;
        assertFalse(AudioGate.flushOnInterrupt(false, start + 200, start + 800));
        assertTrue(AudioGate.flushOnInterrupt(false, start + 900, start + 800));
        assertTrue(AudioGate.flushOnInterrupt(true, start + 200, start + 800));
    }

    @Test
    public void idleTimerIgnoresGatedNoise() {
        assertFalse(AudioGate.refreshIdle(false, false));
        assertTrue(AudioGate.refreshIdle(false, true));
        assertTrue(AudioGate.refreshIdle(true, false));
    }
}
