package com.beibei.voice;

import org.junit.Test;
import static org.junit.Assert.*;

public class StoryPlaybackTest {
    private static String words(int count, String prefix) {
        return prefix + " diễn biến mới trong câu chuyện".repeat(count);
    }

    @Test public void recognizesNaturalRequestsAndHonorsRequestedLength() {
        assertTrue(StoryInterrupt.startPhrase("Anh muốn nghe một câu chuyện ma dài"));
        assertTrue(StoryInterrupt.startPhrase("Ly Ly ơi, kể anh nghe một câu chuyện dài"));
        assertTrue(StoryInterrupt.startPhrase("Anh muốn em kể một câu chuyện"));
        assertTrue(StoryInterrupt.startPhrase("Anh muốn nghe em kể một câu chuyện"));
        assertFalse(StoryInterrupt.startPhrase("Anh muốn kể một câu chuyện"));
        assertFalse(StoryInterrupt.startPhrase("Đừng kể chuyện nữa"));
        assertFalse(StoryInterrupt.startPhrase("Tại sao em kể chuyện ngắn quá?"));
        assertEquals(0, StoryPlayback.targetWords("kể một câu chuyện ngắn"));
        assertEquals(650, StoryPlayback.targetWords("kể chuyện dài"));
        assertEquals(500, StoryPlayback.targetWords("kể truyện khoảng năm phút"));
        assertEquals(1000, StoryPlayback.targetWords("kể truyện 10 phút"));
        assertEquals(750, StoryPlayback.targetWords("kể truyện 1000 từ"));
    }
    @Test public void shortIncompleteChunkContinuesAndTerminalMarkerOnlyCompletesAtEnd() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện dài", 100);
        int ticket = story.complete("Một hôm, cậu bé gặp con quái vật.", 120);
        assertNotEquals(0, ticket);
        assertEquals(ticket, story.complete("", 121)); // duplicate boundary, same one-use ticket
        assertTrue(story.claim(ticket, 130).contains("Còn khoảng"));
        assertNull(story.claim(ticket, 131));
        int embedded = story.complete("Bà nói hết truyện nhưng người nghe biết hành trình vẫn tiếp tục", 140);
        assertNotEquals(0, embedded);
        story.claim(embedded, 150);
        assertEquals(0, story.complete(words(180, "Tiếp theo") + " Hết truyện.", 160));
    }
    @Test public void respectsShortCompleteStoryAndRecoversPrematureLongEndingOnce() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện ngắn", 100);
        assertEquals(0, story.complete("Một cô bé giúp con chim về tổ. Hết truyện.", 150));
        story.start("kể chuyện ngắn", 150);
        assertEquals(0, story.complete("Một câu chuyện ngắn chưa có lời kết chuẩn.", 151));
        story.start("kể chuyện dài", 200);
        int ticket = story.complete("Một cô bé giúp con chim về tổ. Hết truyện.", 201);
        assertTrue(story.claim(ticket, 202).contains("kết quá sớm"));
        assertEquals(0, story.complete("Cô bé lại giúp đàn chim khác. Hết truyện.", 203));
    }
    @Test public void interruptionsAndNewStoryInvalidateOldCallback() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện dài", 1);
        int old = story.complete("Một phần", 2);
        story.pause();
        assertNull(story.claim(old, 3));
        story.resume("kể tiếp", 4);
        int resumed = story.complete("Phần tiếp theo", 5);
        assertNotEquals(0, resumed);
        story.start("kể chuyện khác", 6);
        assertNull(story.claim(resumed, 7));
        assertNotEquals(0, story.complete("Một thế giới mới", 8));
    }
    @Test public void lateTurnCompleteCannotRestartOldCallerRequestAfterBargeIn() {
        StoryPlayback story = new StoryPlayback();
        int oldCaller = story.callerTicket();
        story.start("kể chuyện dài", 1);
        int pending = story.complete("Một phần", 2);
        int requestInFlight = story.callerTicket();
        story.interrupt();
        assertFalse(story.acceptsCallerTicket(oldCaller));
        assertFalse(story.acceptsCallerTicket(requestInFlight));
        assertNull(story.claim(pending, 3));
        int freshCaller = story.callerTicket();
        assertTrue(story.acceptsCallerTicket(freshCaller));
        assertTrue(StoryInterrupt.resumePhrase("em kể tiếp câu chuyện nhé"));
        story.resume("em kể tiếp câu chuyện nhé", 4);
        int next = story.complete("Đoạn tiếp", 5);
        assertNotEquals(0, next);
        assertNotNull(story.claim(next, 6));
        story.reset();
        assertFalse(story.acceptsCallerTicket(freshCaller));
    }
    @Test public void emptyOutputRepeatedAlternatingOrExpiredStoryStops() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện", 1);
        assertEquals(0, story.complete("", 2));
        story.start("kể chuyện", 3);
        int a=story.complete("Phần A", 4);
        story.claim(a, 5);
        int b=story.complete("Phần B", 6);
        story.claim(b, 7);
        assertEquals(0, story.complete("Phần A", 8));
        story.start("kể chuyện", 10);
        int ticket=story.complete("Phần A", 20);
        assertNull(story.claim(ticket, 10+StoryPlayback.MAX_STORY_MS));
    }
    @Test public void requestedStoryCanProceedBeyondNormalIdleWithoutExtendingOrdinaryIdle() {
        WakeTurnGate gate = new WakeTurnGate();
        gate.address(100);
        assertEquals(0, gate.remaining(100+WakeTurnGate.SESSION_IDLE_MS));
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện dài", 100);
        assertEquals(100+WakeTurnGate.SESSION_IDLE_MS, story.protectionUntil(100));
        // A second real narrated segment arrives shortly before the ordinary deadline.
        gate.protectStory(story.protectionUntil(100+WakeTurnGate.SESSION_IDLE_MS-500));
        long later = 100+WakeTurnGate.SESSION_IDLE_MS+5;
        assertTrue(gate.openTurn(later));
        gate.finishStory(later);
        assertEquals(WakeTurnGate.TURN_LIMIT_MS, gate.remaining(later));
        assertTrue(gate.confirmUserSpeech(later+1, "kể tiếp đi"));
        assertEquals(WakeTurnGate.SESSION_IDLE_MS, gate.remaining(later+1));
        gate.reset();
        assertEquals(0, gate.remaining(later+2));
    }
    @Test public void stalledContinuationCanRecoverSameStoryOnlyTwice() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện dài về con chim", 100);
        int t = story.complete("Con chim bay qua núi.", 200);
        assertNotNull(story.claim(t, 300));
        assertFalse(story.stalled(t, 300 + StoryPlayback.RESPONSE_STALL_MS - 1));
        story.progress(1000);
        assertFalse(story.stalled(t, 1000 + StoryPlayback.RESPONSE_STALL_MS - 1));
        assertTrue(story.stalled(t, 1000 + StoryPlayback.RESPONSE_STALL_MS));
        int r = story.recover(36001, "");
        assertNotEquals(0, r);
        assertFalse(story.awaiting(t, 36002));
        String continuation = story.claim(r, 36002);
        assertTrue(continuation.contains("con chim"));
        assertTrue(continuation.contains("Con chim bay qua núi"));
        int second = story.recover(73000, "Chim gặp bạn mới.");
        assertTrue(story.claim(second, 73001).contains("Chim gặp bạn mới"));
        assertEquals(0, story.recover(110000, ""));
    }

    @Test public void missingTranscriptAfterValidSegmentRecoversButDoesNotLoopForever() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện", 1);
        int t = story.complete("Một đoạn rõ ràng.", 2);
        story.claim(t, 3);
        for (int i = 0; i < 2; i++) {
            t = story.complete("", 4 + i * 2);
            assertNotEquals(0, t);
            assertNotNull(story.claim(t, 5 + i * 2));
        }
        assertEquals(0, story.complete("", 9));
    }

    @Test public void stoppingInvalidatesReconnectAndWatchdogTickets() {
        StoryPlayback story = new StoryPlayback();
        story.start("kể chuyện", 1);
        int ticket = story.complete("Một phần", 2);
        story.claim(ticket, 3);
        int recover = story.recover(4, "");
        story.interrupt();
        assertNull(story.claim(recover, 5));
        assertFalse(story.awaiting(ticket, 40000));
        assertEquals(0, story.recover(40001, ""));
    }

    @Test public void longHistoryKeepsOpeningAndLatestDetailsWithinBudget() {
        String source = "mở đầu" + " tình tiết".repeat(500) + " kết thúc";
        String excerpt = StoryPlayback.contextExcerpt(source, 900);
        assertEquals(900, excerpt.length());
        assertTrue(excerpt.startsWith("mở đầu"));
        assertTrue(excerpt.endsWith("kết thúc"));
        assertEquals("ngắn", StoryPlayback.contextExcerpt("ngắn", 900));
    }
}
