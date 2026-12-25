package com.beibei.voice;

/** One policy for the screen, notification and service commands. */
final class VoiceControls {
    enum State { STOPPED, LOADING, WAKE, CONNECTING, SESSION, REMINDING, STOPPING }

    static boolean canStart(State state) { return state == State.STOPPED; }

    static boolean canStop(State state) {
        // Don't discard an already ringing reminder; use its explicit acknowledge/snooze actions.
        return state != State.STOPPED && state != State.STOPPING && state != State.REMINDING;
    }

    static boolean canTalk(State state) { return state == State.WAKE || state == State.STOPPED; }

    static boolean canEndTalk(State state) {
        return state == State.CONNECTING || state == State.SESSION;
    }

    static String talkLabel(State state) {
        switch (state) {
            case CONNECTING: return "Hủy kết nối";
            case SESSION: return "Kết thúc nói chuyện";
            case LOADING: return "Đang chuẩn bị micro…";
            case STOPPING: return "Đang dừng…";
            case REMINDING: return "Đang nhắc lịch";
            case STOPPED: return "Bật Ly Ly & nói chuyện";
            default: return "Nói chuyện ngay";
        }
    }

    static boolean shouldKeepListening(boolean requested, boolean reminderActive) {
        return requested || reminderActive;
    }

    private VoiceControls() {}
}
