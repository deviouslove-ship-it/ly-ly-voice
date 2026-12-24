package com.beibei.voice;

/**
 * Gọi tên hoặc bấm nói để mở phiên; mở lượt tiếp theo không tự gia hạn phiên.
 * Mọi mốc dùng đồng hồ đơn điệu của thiết bị, không dùng giờ thực.
 * Caller đồng bộ truy cập, gồm cả lúc gửi frame và khi đóng luồng.
 */
final class WakeTurnGate {
    static final long SESSION_IDLE_MS = 3 * 60_000L;
    static final long START_WAIT_MS = 6_000L;
    static final long TURN_LIMIT_MS = 20_000L;
    static final long END_SILENCE_MS = 1_100L;

    static final long GREETING_LIMIT_MS = 10_000L;

    private final long endSilenceMs;
    private final long greetingLimitMs;
    private long greetingAt = -1;
    private boolean greetingComplete;
    private long addressedAt = -1;
    // Courtesy window only for a user-requested, bounded story; ordinary idle remains 3 min.
    private long storyUntil = -1;
    private long openedAt = -1;
    private long speechAt = -1;
    private boolean sentAudio;

    WakeTurnGate() {
        this(END_SILENCE_MS, GREETING_LIMIT_MS);
    }

    WakeTurnGate(long endSilenceMs, long greetingLimitMs) {
        this.endSilenceMs = endSilenceMs > 0 ? endSilenceMs : END_SILENCE_MS;
        this.greetingLimitMs = greetingLimitMs > 0 ? greetingLimitMs : GREETING_LIMIT_MS;
    }

    void address(long now) {
        addressedAt = now;
    }

    /** Never revive a session already at its deadline, even with a late transcript. */
    boolean confirmUserSpeech(long now, String transcript) {
        if (remaining(now) == 0 || transcript == null
                || transcript.codePoints().noneMatch(Character::isLetterOrDigit)) return false;
        address(now);
        return true;
    }

    boolean openTurn(long now) {
        if (remaining(now) <= 0) return false;
        greetingAt = -1;
        greetingComplete = false;
        openedAt = now;
        speechAt = -1;
        sentAudio = false;
        return true;
    }

    void awaitGreeting(long now) {
        closeTurn();
        greetingAt = now;
    }

    void finishGreeting() {
        if (isAwaitingGreeting()) greetingComplete = true;
    }

    boolean isAwaitingGreeting() {
        return greetingAt >= 0;
    }

    /** Start the speech window only after the acknowledgement has actually played. */
    boolean openAfterGreeting(long now, boolean playbackPending) {
        if (!isAwaitingGreeting()) return false;
        if (remaining(now) == 0) {
            closeTurn();
            return false;
        }
        // Câu chào đã xong là mở mic ngay, không chờ hàng đợi phát rỗng hẳn:
        // chờ playbackPending từng làm mic không bao giờ mở, hỏi gì cũng im.
        if (!greetingComplete && now - greetingAt < greetingLimitMs) {
            return false;
        }
        return openTurn(now);
    }

    boolean hasSentAudio() {
        return sentAudio;
    }

    boolean isOpen() {
        return openedAt >= 0;
    }

    boolean shouldCloseTurn(long now) {
        return isOpen() && (remaining(now) <= 0 || now - openedAt >= TURN_LIMIT_MS
                || (speechAt < 0 ? now - openedAt >= START_WAIT_MS
                                 : now - speechAt >= endSilenceMs));
    }

    void recorded(long now, boolean voice) {
        if (!isOpen()) return;
        sentAudio = true;
        if (voice) speechAt = now;
    }

    /** Ghi nhận câu nói đã thu sẵn lúc kết nối, trừ ngược khoảng lặng cuối để không chờ thừa. */
    void recordedBufferedSpeech(long now, long trailingQuietMs) {
        if (!isOpen()) return;
        sentAudio = true;
        long backdated = now - Math.max(0L, trailingQuietMs);
        speechAt = Math.max(openedAt - endSilenceMs, backdated);
    }

    boolean closeTurn() {
        boolean flush = sentAudio;
        greetingAt = openedAt = speechAt = -1;
        greetingComplete = false;
        sentAudio = false;
        return flush;
    }

    void protectStory(long until) {
        if (addressedAt >= 0) storyUntil = until;
    }

    /** Give an interrupted/completed story only a brief chance for a reply, not another 3 minutes. */
    boolean finishStory(long now) {
        if (storyUntil <= now + TURN_LIMIT_MS) return false;
        storyUntil = now + TURN_LIMIT_MS;
        return true;
    }

    long remaining(long now) {
        if (addressedAt < 0) return 0;
        return Math.max(0, Math.max(SESSION_IDLE_MS - (now - addressedAt), storyUntil - now));
    }

    void reset() {
        closeTurn();
        addressedAt = -1;
        storyUntil = -1;
    }
}
