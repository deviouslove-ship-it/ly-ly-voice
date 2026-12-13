package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioGateTest {
    @Test
    public void echoIsSilentUntilTheUserActuallyCutsIn() {
        double gate = AudioGate.noiseGate(100);
        assertTrue(AudioGate.replaceWithSilence(true, false, 0, 400, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 1, 1200, 800, gate));
        assertFalse(AudioGate.replaceWithSilence(true, false, 0, 8000, 800, gate));
    }

    @Test
    public void idleTimerIgnoresGatedNoise() {
        assertFalse(AudioGate.refreshIdle(false, false));
        assertTrue(AudioGate.refreshIdle(false, true));
        assertTrue(AudioGate.refreshIdle(true, false));
    }
}
