package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpeakerHintTest {
    @Test
    public void unknownDoesNotDefaultToAnh() {
        String hint = SpeakerHint.liveHint("", false);
        assertTrue(hint.contains("unknown"));
        assertTrue(hint.contains("Không mặc định gọi anh"));
        assertTrue(hint.contains("xưng chị"));
        assertFalse(hint.contains("chưa rõ thì gọi anh"));
        assertEquals(hint, SpeakerHint.liveHint(SpeakerPitch.UNKNOWN, false));
        assertEquals("Khách", SpeakerHint.chatRole(""));
        assertEquals("Khách", SpeakerHint.chatRole(null));
    }

    @Test
    public void childIsAddressedAsBeAndLyLyCallsHerselfChi() {
        String hint = SpeakerHint.liveHint(SpeakerPitch.BAN_NHO, false);
        assertTrue(hint.contains("bạn nhỏ"));
        assertTrue(hint.contains("bé"));
        assertTrue(hint.contains("xưng chị"));
        assertTrue(hint.contains("không xưng em"));
        assertTrue(hint.contains("Không gọi bé là anh"));
        assertEquals("Bạn nhỏ", SpeakerHint.chatRole(SpeakerPitch.BAN_NHO));
    }

    @Test
    public void resumedSessionDropsThePreviousSpeaker() {
        String hint = SpeakerHint.liveHint(SpeakerPitch.CHI, true);
        assertTrue(hint.contains("nối lại"));
        assertTrue(hint.contains("Bỏ cách gọi"));
        assertTrue(hint.contains("chị"));
        assertEquals("Chị", SpeakerHint.chatRole(SpeakerPitch.CHI));
        assertEquals("Anh", SpeakerHint.chatRole(SpeakerPitch.ANH));
    }
}
