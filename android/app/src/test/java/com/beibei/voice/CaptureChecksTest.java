package com.beibei.voice;

import org.junit.Test;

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
}
