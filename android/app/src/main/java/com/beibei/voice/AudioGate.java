package com.beibei.voice;

/** Ngưỡng gửi tiếng vào Gemini Live: vọng loa, ngắt lời, và đồng hồ im lặng. */
public final class AudioGate {
    /**
     * Sàn vọng loa khi Ly Ly đang nói. Bản 2.3 dùng 2600 và loa máy không tự cắt lời.
     * Hạ xuống echoBaseline * 1.8 (khoảng 1440 lúc mới mở miệng) khiến vọng loa Samsung
     * bị gửi lên Gemini, server báo interrupted và AudioTrack bị xóa — anh không nghe thấy gì.
     */
    public static final double MODEL_ECHO_FLOOR = 2600.0;

    private AudioGate() {}

    public static double noiseGate(double noiseFloor) {
        return Math.max(260.0, noiseFloor * 2.4);
    }

    public static double echoCut(double gate, double echoBaseline) {
        return Math.max(MODEL_ECHO_FLOOR, Math.max(gate, echoBaseline * 1.8));
    }

    /**
     * True khi khung này phải thay bằng im lặng trước khi gửi lên Gemini.
     * Chỉ gửi tiếp tiếng đã vượt sàn vọng loa. Khung vừa nhích trên nền nhiễu
     * không được tính là chen lời, nếu không câu chào bị xóa ngay.
     */
    public static boolean replaceWithSilence(boolean modelSpeaking, boolean suppressModelAudio,
                                            int bargeFrames, double rms, double echoBaseline,
                                            double gate) {
        if (modelSpeaking && !suppressModelAudio) {
            double cut = echoCut(gate, echoBaseline);
            if (bargeFrames > 0 && rms >= cut) return false;
            return rms < cut;
        }
        return rms < gate;
    }

    /** Trong vài trăm mili giây đầu câu chào, interrupted giả không được xóa bộ đệm phát. */
    public static boolean flushOnInterrupt(boolean suppressModelAudio, long now, long bargeCooldownUntil) {
        if (suppressModelAudio) return true;
        return now >= bargeCooldownUntil;
    }

    /** Chỉ gia hạn phiên khi Ly Ly đang phát hoặc khi thực sự gửi tiếng người. */
    public static boolean refreshIdle(boolean modelAudible, boolean sentRealAudio) {
        return modelAudible || sentRealAudio;
    }
}
