package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WakeMatchTest {
    @Test
    public void partialMustBeTheWholePhrase() {
        assertTrue(WakeMatch.accept("ly ly", true, Double.NaN));
        assertTrue(WakeMatch.accept("Lý Lý ơi", true, Double.NaN));
        assertFalse(WakeMatch.accept("ừ ly ly ơi giúp", true, Double.NaN));
        assertFalse(WakeMatch.accept("xin chào", true, Double.NaN));
    }

    @Test
    public void finalRejectsLowConfidenceAndSubstringWithoutScore() {
        assertFalse(WakeMatch.accept("ly ly", false, 0.2));
        assertTrue(WakeMatch.accept("ly ly ơi", false, 0.8));
        assertTrue(WakeMatch.accept("alo ly ly ơi nha", false, 0.91));
        assertFalse(WakeMatch.accept("alo ly ly ơi nha", false, Double.NaN));
        assertTrue(WakeMatch.accept("li li", false, Double.NaN));
    }
}
