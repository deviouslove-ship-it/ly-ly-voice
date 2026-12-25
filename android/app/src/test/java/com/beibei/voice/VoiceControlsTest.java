package com.beibei.voice;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.beibei.voice.VoiceControls.State.*;

public class VoiceControlsTest {
    @Test public void stoppedCanStartButCannotSendAStopOrEndCommand() {
        assertTrue(VoiceControls.canStart(STOPPED));
        assertEquals("Bật Ly Ly & nói chuyện", VoiceControls.talkLabel(STOPPED));
        assertTrue(VoiceControls.canTalk(STOPPED));
        assertFalse(VoiceControls.canStop(STOPPED));
        assertFalse(VoiceControls.canEndTalk(STOPPED));
    }

    @Test public void loadingCanBeCancelledButCannotOpenTwoConversations() {
        assertTrue(VoiceControls.canStop(LOADING));
        assertFalse(VoiceControls.canStart(LOADING));
        assertFalse(VoiceControls.canTalk(LOADING));
        assertFalse(VoiceControls.canEndTalk(LOADING));
    }

    @Test public void modelAndMicrophoneReadyCanStartOneConversation() {
        assertTrue(VoiceControls.canTalk(WAKE));
        assertTrue(VoiceControls.canStop(WAKE));
        assertFalse(VoiceControls.canEndTalk(WAKE));
    }

    @Test public void connectingHasACancelInsteadOfAnotherTalkCommand() {
        assertEquals("Hủy kết nối", VoiceControls.talkLabel(CONNECTING));
        assertFalse(VoiceControls.canTalk(CONNECTING));
        assertTrue(VoiceControls.canEndTalk(CONNECTING));
        assertTrue(VoiceControls.canStop(CONNECTING));
    }

    @Test public void activeEndOfConversationIsDistinctFromStopListening() {
        assertEquals("Kết thúc nói chuyện", VoiceControls.talkLabel(SESSION));
        assertFalse(VoiceControls.canTalk(SESSION));
        assertTrue(VoiceControls.canEndTalk(SESSION));
        assertTrue(VoiceControls.canStop(SESSION));
    }

    @Test public void teardownCannotRestartOrQueueADuplicateStop() {
        assertFalse(VoiceControls.canStart(STOPPING));
        assertFalse(VoiceControls.canTalk(STOPPING));
        assertFalse(VoiceControls.canEndTalk(STOPPING));
        assertFalse(VoiceControls.canStop(STOPPING));
    }

    @Test public void remindersDoNotTemporarilyEnablePermanentListening() {
        assertFalse(VoiceControls.canStop(REMINDING));
        assertFalse(VoiceControls.canTalk(REMINDING));
        assertTrue(VoiceControls.shouldKeepListening(false, true));
        assertFalse(VoiceControls.shouldKeepListening(false, false));
        assertTrue(VoiceControls.shouldKeepListening(true, false));
    }
}
