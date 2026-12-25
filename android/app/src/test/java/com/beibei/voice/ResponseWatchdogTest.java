package com.beibei.voice;
import org.junit.Test;
import static org.junit.Assert.*;

public class ResponseWatchdogTest {
    @Test public void idleNeverReconnects() {
        ResponseWatchdog w = new ResponseWatchdog();
        w.progress(100);
        assertFalse(w.stalled(90000));
    }
    @Test public void userInputAndRealProgressDelayRecovery() {
        ResponseWatchdog w = new ResponseWatchdog();
        w.expect(100);
        assertFalse(w.stalled(45099));
        assertTrue(w.stalled(45100));
        w.progress(45000);
        assertFalse(w.stalled(45100));
        assertTrue(w.stalled(90000));
        w.clear();
        assertFalse(w.stalled(999999));
    }
}