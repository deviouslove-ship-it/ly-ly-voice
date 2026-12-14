package com.beibei.voice;

/**
 * Chỉ mở một lượt audio sau khi người dùng gọi tên hoặc bấm nói.
 * Mọi mốc dùng đồng hồ đơn điệu của thiết bị, không dùng giờ thực.
 * Caller đồng bộ truy cập, gồm cả lúc gửi frame và khi đóng luồng.
 */
final class WakeTurnGate {
    static final long SESSION_IDLE_MS = 5 * 60_000L;
    static final long START_WAIT_MS = 6_000L;
    static final long TURN_LIMIT_MS = 20_000L;
    static final long END_SILENCE_MS = 1_100L;

    private long addressedAt = -1;
    private long openedAt = -1;
    private long speechAt = -1;
    private boolean sentAudio;

    void address(long now) {
        addressedAt = now;
    }

    boolean openTurn(long now) {
        if (remaining(now) <= 0) return false;
        openedAt = now;
        speechAt = -1;
        sentAudio = false;
        return true;
    }

    boolean isOpen() {
        return openedAt >= 0;
    }

    boolean shouldCloseTurn(long now) {
        return isOpen() && (remaining(now) <= 0 || now - openedAt >= TURN_LIMIT_MS
                || (speechAt < 0 ? now - openedAt >= START_WAIT_MS
                                 : now - speechAt >= END_SILENCE_MS));
    }

    void recorded(long now, boolean voice) {
        if (!isOpen()) return;
        sentAudio = true;
        if (voice) speechAt = now;
    }

    boolean closeTurn() {
        boolean flush = sentAudio;
        openedAt = speechAt = -1;
        sentAudio = false;
        return flush;
    }

    long remaining(long now) {
        return addressedAt < 0 ? 0 : Math.max(0, SESSION_IDLE_MS - (now - addressedAt));
    }

    void reset() {
        closeTurn();
        addressedAt = -1;
    }
}
