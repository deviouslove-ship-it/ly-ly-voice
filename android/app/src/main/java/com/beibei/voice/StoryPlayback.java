package com.beibei.voice;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded continuation of one explicitly requested story; not a story catalog. */
final class StoryPlayback {
    static final long MAX_STORY_MS = 15 * 60_000L;
    static final int MAX_CONTINUATIONS = 20;
    private static final Pattern DURATION = Pattern.compile("(?:khoảng |tầm |trong )?(\\d{1,3}|một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười) phút");
    private static final Pattern WORDS = Pattern.compile("(\\d{1,4}) từ");
    private static final Pattern FINISHED = Pattern.compile("(?:^| )(?:hết truyện|câu chuyện đến đây là hết|kết thúc câu chuyện)$");
    private static final Pattern SHORT = Pattern.compile("(?:^| )(?:ngắn gọn|ngắn|mẩu chuyện ngắn)(?: |$)");
    private static final Pattern LONG = Pattern.compile("(?:^| )(?:dài|dài hơn|thật dài|chi tiết)(?: |$)");
    private boolean active;
    private long deadline;
    private int minimumWords;
    private int words;
    private int remainingParts;
    private int generation;
    private int callerEpoch;
    private boolean pending;
    private final Set<String> seenSegments = new HashSet<>();
    private boolean earlyEnding;
    private boolean rescuedEarlyEnding;
    // Recover a disconnected continuation at most twice, preserving the same story.
    private int recoveries;
    private String originalRequest = "";
    private String latestSegment = "";
    private boolean recovering;
    private int inFlightTicket;
    private long lastProgress;
    static final long RESPONSE_STALL_MS = 35_000L;

    synchronized void start(String request, long now) {
        reset();
        active = true;
        deadline = now + MAX_STORY_MS;
        originalRequest = request == null ? "" : request;
        minimumWords = targetWords(request);
        remainingParts = MAX_CONTINUATIONS;
    }

    synchronized void resume(String request, long now) {
        if (deadline == 0 || now >= deadline || remainingParts == 0) {
            start(request, now);
            return;
        }
        active = true;
        generation++;
        pending = false;
    }

    synchronized void pause() {
        active = false;
        pending = false;
        inFlightTicket = 0;
        recovering = false;
        generation++;
    }

    /** A local/server interruption invalidates the old caller transcript as well as callbacks. */
    synchronized void interrupt() {
        pause();
        callerEpoch++;
    }

    synchronized int callerTicket() { return callerEpoch; }

    synchronized boolean acceptsCallerTicket(int ticket) {
        return ticket == callerEpoch;
    }

    synchronized void reset() {
        interrupt();
        deadline = 0;
        minimumWords = words = remainingParts = 0;
        seenSegments.clear();
        earlyEnding = false;
        rescuedEarlyEnding = false;
        recoveries = 0;
        originalRequest = latestSegment = "";
        lastProgress = 0;
    }

    synchronized boolean active(long now) {
        return active && now < deadline && remainingParts > 0;
    }

    /** Refresh only at a genuine new narrated segment; a stalled model cannot hold the mic open for 15 minutes. */
    synchronized long protectionUntil(long now) {
        return Math.min(deadline, now + WakeTurnGate.SESSION_IDLE_MS);
    }

    /** Returns an opaque, one-use continuation ticket, or zero if the turn is done. */
    synchronized int complete(String transcript, long now) {
        if (!active(now)) { pause(); return 0; }
        // A duplicated boundary while the previous ticket is queued is not a new segment.
        if (pending) return generation;
        if (minimumWords == 0) { pause(); return 0; }
        // Null/empty output and exact repeated segments are not evidence of progress.
        String normalized = StoryInterrupt.normalize(transcript);
        if (normalized.isEmpty()) {
            // A missing output transcript can follow an otherwise valid continuation.
            // Try at most twice from the last confirmed segment rather than going mute.
            int retry = recover(now, "");
            if (retry != 0) return retry;
            pause();
            return 0;
        }
        if (!seenSegments.add(normalized)) {
            pause();
            return 0;
        }
        inFlightTicket = 0;
        latestSegment = contextExcerpt(transcript, 1400);
        words += normalized.split(" ").length;
        boolean finished = FINISHED.matcher(normalized).find();
        if (finished && (words >= minimumWords || rescuedEarlyEnding)) {
            pause();
            return 0;
        }
        // Only one rescue for a premature spoken ending: never replay a finished tale.
        earlyEnding = finished;
        if (finished) rescuedEarlyEnding = true;
        pending = true;
        return ++generation;
    }

    synchronized boolean pending(int ticket, long now) {
        return ticket != 0 && ticket == generation && pending && active(now);
    }

    /** Returns the next system nudge at most once. It is not caller speech or a new story. */
    synchronized String claim(int ticket, long now) {
        if (!pending(ticket, now)) return null;
        pending = false;
        remainingParts--;
        inFlightTicket = ticket;
        lastProgress = now;
        int missing = Math.max(0, minimumWords - words);
        String instruction = "(Tiếp nối đúng truyện vừa kể với cùng nhân vật và tình tiết, không bắt đầu truyện khác, "
                + "không lặp hay tóm tắt phần đã kể, không hỏi có muốn nghe tiếp không. ";
        if (recovering) {
            instruction += "Phiên bị gián đoạn, hãy tiếp tục tự nhiên chứ không bắt đầu lại. Yêu cầu ban đầu: "
                    + contextExcerpt(originalRequest, 400) + ". Đoạn gần nhất: " + latestSegment + ". ";
            recovering = false;
        }
        if (earlyEnding && missing > 0) {
            instruction += "Truyện vừa kết quá sớm; bổ sung diễn biến hoặc hậu truyện tự nhiên, không nhắc lại lời kết vừa nói. ";
        }
        if (missing > 0 && remainingParts > 0) {
            instruction += "Còn khoảng " + missing + " từ để đạt độ dài yêu cầu: kể một cảnh tiếp theo có diễn biến mới, "
                    + "chưa nói Hết truyện cho đến khi đã đủ độ dài và có kết thúc thực sự.";
        } else {
            instruction += "Hoàn thành mạch còn dang dở, giải quyết cao trào và chỉ nói Hết truyện ở cuối.";
        }
        return instruction + ")";
    }

    synchronized void progress(long now) {
        if (inFlightTicket != 0) lastProgress = now;
    }

    synchronized boolean stalled(int ticket, long now) {
        return active(now) && inFlightTicket == ticket && now - lastProgress >= RESPONSE_STALL_MS;
    }

    synchronized boolean awaiting(int ticket, long now) {
        return active(now) && inFlightTicket == ticket;
    }

    synchronized int recover(long now, String partial) {
        if (!active(now) || recoveries >= 2 || minimumWords == 0) return 0;
        if (partial != null && !partial.trim().isEmpty()) latestSegment = contextExcerpt(partial, 1400);
        // Do not recover a story that never produced a segment.
        if (latestSegment.isEmpty()) return 0;
        recoveries++;
        recovering = true;
        inFlightTicket = 0;
        pending = true;
        return ++generation;
    }

    static String contextExcerpt(String text, int budget) {
        if (text == null || budget <= 0) return "";
        if (text.length() <= budget) return text;
        if (budget < 12) return text.substring(0, budget);
        String marker = " … ";
        int head = (budget - marker.length()) / 2;
        return text.substring(0, head) + marker
                + text.substring(text.length() - (budget - marker.length() - head));
    }

    static int targetWords(String request) {
        String text = StoryInterrupt.normalize(request);
        Matcher words = WORDS.matcher(text);
        if (words.find()) return Math.max(0, Math.min(1800, Integer.parseInt(words.group(1)) * 3 / 4));
        Matcher duration = DURATION.matcher(text);
        if (duration.find()) {
            String value = duration.group(1);
            int minutes;
            if (Character.isDigit(value.charAt(0))) minutes = Integer.parseInt(value);
            else {
                switch (value) {
                    case "một": minutes = 1; break;
                    case "hai": minutes = 2; break;
                    case "ba": minutes = 3; break;
                    case "bốn": minutes = 4; break;
                    case "năm": minutes = 5; break;
                    case "sáu": minutes = 6; break;
                    case "bảy": minutes = 7; break;
                    case "tám": minutes = 8; break;
                    case "chín": minutes = 9; break;
                    default: minutes = 10;
                }
            }
            return Math.max(0, Math.min(1800, minutes * 100));
        }
        if (SHORT.matcher(text).find()) return 0; // honor a short requested story.
        return LONG.matcher(text).find() ? 650 : 380;
    }
}
