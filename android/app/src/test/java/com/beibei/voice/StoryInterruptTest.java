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
        assertFalse(StoryInterrupt.haltPhrase("Ly Ly ơi"));
        assertFalse(StoryInterrupt.haltPhrase("ly ly"));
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
    }

    @Test
    public void distinguishesPauseContinuationAndGoodbye() {
        assertTrue(StoryInterrupt.haltPhrase("Ly Ly ơi, dừng kể nhé"));
        assertFalse(StoryInterrupt.haltPhrase("Ly Ly ơi, cho anh hỏi"));
        assertFalse(StoryInterrupt.haltPhrase("đừng dừng"));
        assertFalse(StoryInterrupt.haltPhrase("chỉ một chút thôi"));
        assertTrue(StoryInterrupt.resumePhrase("thôi nhé, kể tiếp đi"));
        assertFalse(StoryInterrupt.endPhrase("thôi nhé, kể tiếp đi"));
        assertFalse(StoryInterrupt.endPhrase("thôi nhé"));
        assertFalse(StoryInterrupt.endPhrase("kể chuyện tạm biệt mùa hè"));
        assertTrue(StoryInterrupt.endPhrase("Ly Ly ơi, tạm biệt em nhé"));
    }

    @Test
    public void quietCommandsAreDistinctFromNegationAndPause() {
        assertTrue(StoryInterrupt.quietPhrase("Lyly im lặng!"));
        assertTrue(StoryInterrupt.quietPhrase("Ly Ly, giữ trật tự nhé"));
        assertTrue(StoryInterrupt.quietPhrase("Ly Ly ơi, đừng nói nữa"));
        assertFalse(StoryInterrupt.quietPhrase("đừng im lặng"));
        assertFalse(StoryInterrupt.quietPhrase("im lặng là gì"));
        assertFalse(StoryInterrupt.quietPhrase("Ly Ly hỏi vì sao cần giữ trật tự"));
        assertFalse(StoryInterrupt.quietPhrase("dừng kể"));
    }

    @Test
    public void naturalVietnameseStoryStartAndStopPhrasesMatch() {
        assertTrue(StoryInterrupt.startPhrase("Hãy kể chuyện Tấm Cám"));
        assertTrue(StoryInterrupt.startPhrase("Ly Ly ơi, kể cho bé nghe một câu chuyện"));
        assertTrue(StoryInterrupt.haltPhrase("dừng lại đi em ơi"));
        assertTrue(StoryInterrupt.haltPhrase("thôi không nghe nữa"));
        assertFalse(StoryInterrupt.haltPhrase("đừng dừng"));
    }
}
