package com.beibei.voice;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StoryInterruptTest {
    @Test
    public void stopWordsHaltTheStory() {
        assertTrue(StoryInterrupt.haltPhrase("tạm dừng"));
        assertTrue(StoryInterrupt.haltPhrase("Tạm dừng đi"));
        assertTrue(StoryInterrupt.haltPhrase("xin tạm dừng"));
        assertTrue(StoryInterrupt.haltPhrase("dừng"));
        assertTrue(StoryInterrupt.haltPhrase("dừng lại"));
        assertTrue(StoryInterrupt.haltPhrase("thôi"));
        assertTrue(StoryInterrupt.haltPhrase("thôi nhé"));
        assertTrue(StoryInterrupt.haltPhrase("im"));
        assertTrue(StoryInterrupt.haltPhrase("im lặng"));
        assertTrue(StoryInterrupt.haltPhrase("Ly Ly ơi"));
        assertTrue(StoryInterrupt.haltPhrase("ly ly"));
        assertTrue(StoryInterrupt.haltPhrase("ngừng kể"));
    }

    @Test
    public void echoOfOrdinaryWordsDoesNotHalt() {
        assertFalse(StoryInterrupt.haltPhrase(""));
        assertFalse(StoryInterrupt.haltPhrase(null));
        assertFalse(StoryInterrupt.haltPhrase("[unk]"));
        assertFalse(StoryInterrupt.haltPhrase("chim sẻ"));
        assertFalse(StoryInterrupt.haltPhrase("kim"));
        assertFalse(StoryInterrupt.haltPhrase("đừng lo"));
        assertFalse(StoryInterrupt.haltPhrase("cảm ơn"));
        assertFalse(StoryInterrupt.haltPhrase("kể chuyện"));
        assertFalse(StoryInterrupt.haltPhrase("kể tiếp"));
    }

    @Test
    public void resumeOnlyOnKeTiep() {
        assertTrue(StoryInterrupt.resumePhrase("kể tiếp"));
        assertTrue(StoryInterrupt.resumePhrase("kể tiếp đi"));
        assertTrue(StoryInterrupt.resumePhrase("em kể tiếp câu chuyện"));
        assertFalse(StoryInterrupt.resumePhrase("kể chuyện"));
        assertFalse(StoryInterrupt.resumePhrase("tạm dừng"));
        assertTrue(StoryInterrupt.HALT_NOTICE.contains("kể tiếp"));
        assertTrue(StoryInterrupt.HALT_NOTICE.contains("không nói nốt"));
        assertFalse(StoryInterrupt.HALT_NOTICE.contains("tự nối"));
    }
}
