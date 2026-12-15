package com.beibei.voice;

import org.junit.Test;
import java.util.ArrayDeque;
import static org.junit.Assert.*;

public class ConnectAudioBufferTest {
    @Test public void leadingQuietIsBoundedAndSpeechRemainsInOrder() {
        ConnectAudioBuffer pending = new ConnectAudioBuffer(10, 2, 4);
        pending.add(new byte[]{1, 1}, 2, false);
        pending.add(new byte[]{2, 2}, 2, false);
        byte[] frame = {3, 3};
        pending.add(frame, 2, true);
        frame[0] = 99;
        pending.add(new byte[]{4, 4}, 2, true);
        ArrayDeque<byte[]> out = pending.takeSpeech();
        assertArrayEquals(new byte[]{2, 2}, out.removeFirst());
        assertArrayEquals(new byte[]{3, 3}, out.removeFirst());
        assertArrayEquals(new byte[]{4, 4}, out.removeFirst());
        assertTrue(out.isEmpty());
        assertTrue(pending.takeSpeech().isEmpty());
    }

    @Test public void capsAudioAndKeepsTheStartEvenOnSlowConnection() {
        ConnectAudioBuffer pending = new ConnectAudioBuffer(6, 2, 2);
        pending.add(new byte[]{1, 2, 3, 4}, 4, true);
        pending.add(new byte[]{5, 6, 7, 8}, 4, true);
        pending.add(new byte[]{9, 10}, 2, true);
        ArrayDeque<byte[]> out = pending.takeSpeech();
        assertArrayEquals(new byte[]{1, 2, 3, 4}, out.removeFirst());
        assertArrayEquals(new byte[]{5, 6}, out.removeFirst());
        assertTrue(out.isEmpty());
    }

    @Test public void ignoresNoiseSpikeAndClearsOnNextSession() {
        ConnectAudioBuffer pending = new ConnectAudioBuffer(12, 4, 4);
        pending.add(new byte[]{0, 0}, 2, false);
        pending.add(new byte[]{1, 1, 1}, 3, true);
        assertTrue(pending.takeSpeech().isEmpty());
        pending.add(new byte[]{2, 2, 2, 2}, 4, true);
        pending.clear();
        assertTrue(pending.takeSpeech().isEmpty());
    }
    @Test public void isolatedClickDoesNotBlockAQuietCommandLater() {
        ConnectAudioBuffer b = new ConnectAudioBuffer(16, 6, 4);
        org.junit.Assert.assertFalse(b.addAndReady(new byte[]{1, 0}, 2, true));
        org.junit.Assert.assertFalse(b.addAndReady(new byte[6], 6, false));
        org.junit.Assert.assertFalse(b.addAndReady(new byte[]{2, 0}, 2, true));
        org.junit.Assert.assertTrue(b.addAndReady(new byte[]{3, 0}, 2, true));
        java.util.ArrayDeque<byte[]> frames = b.takeSpeech();
        org.junit.Assert.assertArrayEquals(new byte[6], frames.removeFirst());
        org.junit.Assert.assertArrayEquals(new byte[]{2, 0}, frames.removeFirst());
        org.junit.Assert.assertArrayEquals(new byte[]{3, 0}, frames.removeFirst());
    }

    @Test public void connectFrameDropsShortTrailingOiButKeepsRealQuestionAndChunks() {
        ConnectAudioBuffer buf = new ConnectAudioBuffer(24, 4, 8);
        // Trailing "ơi" (4 bytes < 8) followed by 4 bytes silence is discarded.
        assertFalse(buf.addConnectFrame(new byte[]{1, 2, 3, 4}, 4, true));
        assertFalse(buf.addConnectFrame(new byte[]{0, 0, 0, 0}, 4, false));
        assertTrue(buf.takeSpeech().isEmpty());

        // Real question (8 bytes >= 8) followed by 6 bytes silence is kept with trailing quiet tracked.
        assertFalse(buf.addConnectFrame(new byte[]{10, 11, 12, 13}, 4, true));
        assertTrue(buf.addConnectFrame(new byte[]{14, 15, 16, 17}, 4, true));
        assertTrue(buf.addConnectFrame(new byte[]{0, 0, 0, 0, 0, 0}, 6, false));
        assertEquals(6, buf.trailingQuietBytes());

        ArrayDeque<byte[]> merged = buf.takeSpeechChunked(6);
        assertEquals(3, merged.size());
        assertArrayEquals(new byte[]{10, 11, 12, 13, 14, 15}, merged.removeFirst());
        assertArrayEquals(new byte[]{16, 17, 0, 0, 0, 0}, merged.removeFirst());
        assertArrayEquals(new byte[]{0, 0}, merged.removeFirst());
    }
}
