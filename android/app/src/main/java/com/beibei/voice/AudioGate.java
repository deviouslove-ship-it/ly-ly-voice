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
        return Math.max(170.0, noiseFloor * 2.1);
    }

    /** Gain for recognizer only. Do not amplify very low-level room noise. */
    static double wakeGain(double rms) {
        return rms >= 140.0 ? Math.max(0.5, Math.min(3.5, 2600.0 / rms)) : 1.0;
    }

    public static double echoCut(double gate, double echoBaseline) {
        // 1.8 × baseline không kẹp sẽ leo tới ~3600 sau vài giây kể chuyện
        // (baseline trôi theo vọng ~2000) và nuốt "tạm dừng" nói đè loa.
        // Sàn 2600 vẫn chặn vọng M21 đo được (1200–2000).
        double adaptive = echoBaseline * 1.8;
        if (adaptive > 3000.0) adaptive = 3000.0;
        return Math.max(MODEL_ECHO_FLOOR, Math.max(gate, adaptive));
    }

    /**
     * Mức coi là người nghe nói đè loa. Bản cũ max(3000, baseline × 2.2) thành
     * 4400 khi baseline đã bám vọng, nên ngắt lời không bao giờ đủ ngưỡng.
     * Kẹp 3000–3400: vẫn cao hơn vọng M21 (1200–2000) để Ly Ly không tự cắt.
     */
    public static double bargeLevel(double echoBaseline) {
        double level = Math.max(3000.0, echoBaseline * 1.55);
        if (level > 3400.0) level = 3400.0;
        return level;
    }

    /**
     * Chỉ nới ngưỡng sau khi đo được nền vọng đủ yên trên đường loa máy có AEC.
     * Nếu chưa biết tuyến âm thanh hoặc vọng cao thì giữ nguyên ngưỡng cũ.
     */
    public static double bargeCandidateLevel(double echoBaseline, double noiseGate,
                                             boolean verifiedQuietRoute) {
        if (!verifiedQuietRoute || echoBaseline > 1700.0) return bargeLevel(echoBaseline);
        return Math.max(noiseGate * 1.2, Math.max(1800.0,
                Math.max(echoBaseline * 1.5, echoBaseline + 550.0)));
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
