package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WakeMatchTest {
    @Test
    public void partialMatchesExactOrInsideWakePhrase() {
        assertTrue(WakeMatch.accept("ly ly", true, Double.NaN));
        assertTrue(WakeMatch.accept("Lý Lý ơi", true, Double.NaN));
        assertTrue(WakeMatch.accept("ừ ly ly ơi giúp", true, Double.NaN));
        assertFalse(WakeMatch.accept("xin chào", true, Double.NaN));
    }

    @Test
    public void partialAcceptsGrammarFillersAndJoinedName() {
        assertTrue(WakeMatch.accept("ly ly [unk]", true, Double.NaN));
        assertTrue(WakeMatch.accept("[unk] li li [unk]", true, Double.NaN));
        assertTrue(WakeMatch.accept("lyly", true, Double.NaN));
        assertTrue(WakeMatch.accept("LiLi ơi", true, Double.NaN));
        assertFalse(WakeMatch.accept("[unk]", true, Double.NaN));
    }

    @Test
    public void finalRejectsLowConfidenceAndSubstringWithoutScore() {
        assertFalse(WakeMatch.accept("ly ly", false, 0.2));
        assertTrue(WakeMatch.accept("ly ly ơi", false, 0.8));
        assertTrue(WakeMatch.accept("alo ly ly ơi nha", false, 0.91));
        assertFalse(WakeMatch.accept("alo ly ly ơi nha", false, Double.NaN));
        assertTrue(WakeMatch.accept("li li", false, Double.NaN));
    }

    @Test
    public void finalAcceptsVoskLikelihoodThatIsNotAProbability() {
        assertTrue(WakeMatch.accept("ly ly", false, 175.55));
        assertTrue(WakeMatch.accept("lý lý", false, -12.4));
        assertFalse(WakeMatch.accept("xin chào", false, 175.55));
        assertFalse(WakeMatch.accept("xin chào", false, -12.4));
    }

    @Test
    public void resultJsonSurvivesLocaleCommaAndUnk() {
        assertTrue(WakeMatch.acceptResultJson(
                "{\"alternatives\":[{\"confidence\":175,55,\"text\":\"ly ly\"}]}"));
        assertTrue(WakeMatch.acceptResultJson(
                "{\"alternatives\":[{\"confidence\":-8.2,\"text\":\"ly ly [unk]\"}]}"));
        assertFalse(WakeMatch.acceptResultJson(
                "{\"alternatives\":[{\"confidence\":0.2,\"text\":\"ly ly\"}]}"));
        assertTrue(WakeMatch.acceptResultJson("{\"text\":\"li li\"}"));
        assertTrue(WakeMatch.acceptResultJson(
                "{\"alternatives\" : [{ \"confidence\" : 361,78, \"text\" : \"ly ly\" }]}"));
    }

    @Test public void standbyRequiresTheTopCompleteWakePhrase() {
        assertTrue(WakeMatch.acceptStandbyResult("{\"text\":\"Ly Ly ơi [unk]\"}"));
        assertFalse(WakeMatch.acceptStandbyResult("{\"text\":\"ly ly giữ trật tự\"}"));
        assertFalse(WakeMatch.acceptStandbyResult("{\"text\":\"anh nói về ly ly\"}"));
        assertFalse(WakeMatch.acceptStandbyResult("{\"alternatives\":[{\"confidence\":20,\"text\":\"ly ly im lặng\"},{\"confidence\":18,\"text\":\"ly ly\"}]}"));
    }

    @Test
    public void extractTextsHandlesNBestAlternativesAndFlatJson() {
        java.util.List<String> nbest = WakeMatch.extractTexts(
                "{\"alternatives\":[{\"confidence\":12,5,\"text\":\"ừ [unk]\"},{\"confidence\":9,1,\"text\":\"rồi\"}]}");
        org.junit.Assert.assertEquals(2, nbest.size());
        org.junit.Assert.assertEquals("ừ", nbest.get(0));
        org.junit.Assert.assertEquals("rồi", nbest.get(1));

        java.util.List<String> flat = WakeMatch.extractTexts("{\"text\":\"biết rồi\"}");
        org.junit.Assert.assertEquals(1, flat.size());
        org.junit.Assert.assertEquals("biết rồi", flat.get(0));
    }
}
