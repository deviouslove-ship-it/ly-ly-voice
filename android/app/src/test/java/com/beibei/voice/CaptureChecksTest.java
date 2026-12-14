package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CaptureChecksTest {
    @Test
    public void samsungM21RatesStillOpenTheMic() {
        assertTrue(CaptureChecks.reportedRateUsable(0));
        assertTrue(CaptureChecks.reportedRateUsable(16000));
        assertTrue(CaptureChecks.reportedRateUsable(44100));
        assertTrue(CaptureChecks.reportedRateUsable(48000));
        assertFalse(CaptureChecks.reportedRateUsable(-1));
        assertFalse(CaptureChecks.reportedRateUsable(-2));
    }

    @Test
    public void pitchUsesTheBufferRateNotALyingHalReport() {
        assertEquals(16000, CaptureChecks.pcmRateForPitch(16000, 0));
        assertEquals(16000, CaptureChecks.pcmRateForPitch(16000, 16000));
        assertEquals(16000, CaptureChecks.pcmRateForPitch(16000, 44100));
        assertEquals(16000, CaptureChecks.pcmRateForPitch(16000, 48000));
        assertEquals(48000, CaptureChecks.pcmRateForPitch(48000, 48000));
    }
}
