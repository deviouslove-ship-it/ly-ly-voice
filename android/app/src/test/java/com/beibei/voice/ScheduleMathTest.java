package com.beibei.voice;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ScheduleMathTest {
    private static final long DAY = ScheduleMath.DAY_MS;

    @Test
    public void nextDailyJumpsFarPastInOneStep() {
        long trigger = ScheduleMath.EARLIEST_VALID_MS + DAY;
        long now = trigger + 500 * DAY + 5_000L;
        long next = ScheduleMath.nextDaily(trigger, now);
        assertTrue(next > now);
        assertEquals(0L, (next - trigger) % DAY);
        assertTrue(next - now <= DAY);
    }

    @Test
    public void nextDailyRejectsCorruptAndTooFarFuture() {
        assertEquals(-1L, ScheduleMath.nextDaily(ScheduleMath.EARLIEST_VALID_MS - DAY, 1_800_000_000_000L));
        long now = 1_800_000_000_000L;
        assertEquals(-1L, ScheduleMath.nextDaily(now + 400L * DAY, now));
    }

    @Test
    public void nextDailyKeepsFutureInstant() {
        long now = 1_800_000_000_000L;
        long future = now + 2 * DAY + 60_000L;
        assertEquals(future, ScheduleMath.nextDaily(future, now));
    }

    @Test
    public void managedDailyKeepsDeliveryGraceAndRollsAfterThat() {
        long today = 1_800_000_000_000L;
        long justPast = today + 30_000L;
        assertEquals(today, ScheduleMath.managedDailyTrigger(today, justPast));
        long later = today + 5 * 60_000L;
        long next = ScheduleMath.managedDailyTrigger(today, later);
        assertEquals(today + DAY, next);
    }

    @Test
    public void oneShotRollsWithinADayAndRejectsOlder() {
        long at = 1_800_000_000_000L;
        long sameMoment = ScheduleMath.normalizeOneShot(at, at);
        assertEquals(at, sameMoment);
        long laterToday = at + 3 * 60 * 60 * 1000L;
        assertEquals(at + DAY, ScheduleMath.normalizeOneShot(at, laterToday));
        assertEquals(-1L, ScheduleMath.normalizeOneShot(at, at + 2 * DAY));
        assertEquals(at + DAY, ScheduleMath.normalizeOneShot(at + DAY, at));
    }

    @Test
    public void alarmDeliveryRefusesFarPast() {
        long now = 1_800_000_000_000L;
        assertEquals(-1L, ScheduleMath.alarmDeliveryTime(now - 3 * DAY, now));
        assertEquals(now + 1_500L, ScheduleMath.alarmDeliveryTime(now - 20_000L, now));
        assertEquals(now + DAY, ScheduleMath.alarmDeliveryTime(now + DAY, now));
    }

    @Test
    public void makeupWindowSkipsTheImmediateInstant() {
        long now = 1_800_000_000_000L;
        assertTrue(ScheduleMath.shouldMakeup(now - 500L, now));
        assertTrue(ScheduleMath.shouldMakeup(now - 10 * 60_000L, now));
        assertFalse(ScheduleMath.shouldMakeup(now - 40 * 60_000L, now));
    }

    @Test
    public void repeatDefaultsToOnceAndClockRejectsRolloverValues() {
        assertFalse(ScheduleMath.isDailyRepeat(null));
        assertFalse(ScheduleMath.isDailyRepeat(""));
        assertFalse(ScheduleMath.isDailyRepeat("once"));
        assertTrue(ScheduleMath.isDailyRepeat("daily"));
        assertFalse(ScheduleMath.validClock(25, 0));
        assertFalse(ScheduleMath.validClock(7, 60));
        assertTrue(ScheduleMath.validClock(0, 0));
        assertTrue(ScheduleMath.validClock(23, 59));
    }

    @Test
    public void deleteKeywordIgnoresVoiceReminders() {
        assertFalse(ScheduleMath.shouldApplyDeleteKeyword(null, "đưa Kem đi học", "Kem"));
        assertFalse(ScheduleMath.shouldApplyDeleteKeyword("", "đưa Kem đi học", "kem"));
        assertTrue(ScheduleMath.shouldApplyDeleteKeyword("school", "đưa Kem đi học", "Kem"));
        assertFalse(ScheduleMath.shouldApplyDeleteKeyword("school", "uống nước", "Kem"));
        assertFalse(ScheduleMath.shouldApplyDeleteKeyword("school", "đưa Kem đi học", " "));
    }

    @Test
    public void oneShotWithDateAndNoRepeatUsesThatDate() {
        long now = ict(2026, 12, 13, 10, 0);
        for (String repeat : new String[]{null, "", "once"}) {
            long at = ScheduleMath.vercelTriggerAt(repeat, " 2026-12-20 ", 7, 20, now);
            assertVietnam(at, 2026, 12, 20, 7, 20);
            assertNotEquals(ict(2026, 12, 13, 7, 20), at);
        }
    }

    @Test
    public void oneShotWithoutDateUsesTodayAndDailyIgnoresDate() {
        long now = ict(2026, 12, 13, 6, 0);
        long today = ScheduleMath.vercelTriggerAt(null, "", 7, 20, now);
        assertVietnam(today, 2026, 12, 13, 7, 20);
        long daily = ScheduleMath.vercelTriggerAt("daily", "2026-12-20", 7, 20, now);
        assertVietnam(daily, 2026, 12, 13, 7, 20);
    }

    @Test
    public void oneShotRejectsBadDatesAndLongPast() {
        long now = ict(2026, 12, 13, 10, 0);
        assertEquals(-1L, ScheduleMath.vercelTriggerAt("once", "2026-02-31", 7, 20, now));
        assertEquals(-1L, ScheduleMath.vercelTriggerAt(null, "2026-12-01", 7, 20, now));
        long recent = ScheduleMath.vercelTriggerAt("once", "2026-12-13", 9, 50, now);
        assertVietnam(recent, 2026, 12, 13, 9, 50);
    }

    private static long ict(int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        cal.setLenient(false);
        cal.clear();
        cal.setTimeZone(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        cal.set(year, month - 1, day, hour, minute, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static void assertVietnam(long at, int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        cal.setTimeInMillis(at);
        assertEquals(year, cal.get(Calendar.YEAR));
        assertEquals(month - 1, cal.get(Calendar.MONTH));
        assertEquals(day, cal.get(Calendar.DAY_OF_MONTH));
        assertEquals(hour, cal.get(Calendar.HOUR_OF_DAY));
        assertEquals(minute, cal.get(Calendar.MINUTE));
    }

    @Test
    public void alarmRequestCodesStayDistinctForSnoozeAndLargeIds() {
        int a = ScheduleMath.alarmRequestCode(1L, false);
        int b = ScheduleMath.alarmRequestCode(1L, true);
        int c = ScheduleMath.alarmRequestCode(2L, false);
        assertNotEquals(a, b);
        assertNotEquals(a, c);
        int big = ScheduleMath.alarmRequestCode(3_000_000_000L, false);
        int bigSnooze = ScheduleMath.alarmRequestCode(3_000_000_000L, true);
        assertNotEquals(big, bigSnooze);
        assertEquals(a, ScheduleMath.alarmRequestCode(1L, false));
    }
}
