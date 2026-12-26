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

    /**
     * Ngưỡng tiếng nói khi lượt trò chuyện đã mở sau từ khóa.
     * Thấp hơn nhẹ so với ngưỡng nền chung để không nuốt giọng nói ở xa (140–170 RMS)
     * mà Vosk đã nghe được qua wakeGain.
     */
    public static double liveSpeechGate(double noiseFloor) {
        return Math.max(135.0, noiseFloor * 1.9);
    }

    /**
     * Hiệu chuẩn nền nhiễu phòng khi đang rảnh (WAKE / SESSION chờ) để phòng có quạt/TV
     * không làm kẹt noiseFloor ở 120 và không khiến mic treo đủ 20 giây.
     */
    public static double adaptAmbientNoiseFloor(double currentFloor, double rms) {
        double floor = Math.max(30.0, Math.min(600.0, currentFloor));
        double sample = Math.max(0.0, rms);
        if (sample < floor) {
            return Math.max(30.0, floor * 0.95 + sample * 0.05);
        }
        if (sample < 900.0) {
            return Math.min(600.0, floor * 0.992 + sample * 0.008);
        }
        return floor;
    }

    /** Gain for recognizer only. Do not amplify very low-level room noise. */
    static double wakeGain(double rms) {
        return rms >= 140.0 ? Math.max(0.5, Math.min(3.5, 2600.0 / rms)) : 1.0;
    }

    /**
     * Khuếch đại nhẹ giọng nói ở xa khi gửi lên Gemini Live, chỉ nâng khi tín hiệu
     * thực sự vượt nền phòng để tránh đẩy tạp âm.
     */
    public static double liveGain(double rms, double noiseFloor) {
        double threshold = Math.max(120.0, noiseFloor * 1.6);
        if (rms < threshold) return 1.0;
        return Math.max(0.6, Math.min(2.8, 1800.0 / rms));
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
        // Lower only on a measured quiet AEC route, not on raw speaker echo.
        if (echoBaseline <= 1000.0) {
            return Math.max(noiseGate * 1.2, Math.max(1250.0,
                    Math.max(echoBaseline * 1.5, echoBaseline + 350.0)));
        }
        return Math.max(noiseGate * 1.2, Math.max(1800.0,
                Math.max(echoBaseline * 1.5, echoBaseline + 550.0)));
    }

    /** Local constrained ASR may listen below automatic barge threshold after calibration.
     * These frames never go upstream or stop playback without an exact final command. */
    static double localCommandLevel(double echoBaseline, double noiseGate,
                                    boolean calibrated, boolean verifiedQuietRoute) {
        if (!calibrated) return echoCut(noiseGate, echoBaseline);
        if (verifiedQuietRoute && echoBaseline <= 1700.0) {
            return Math.max(noiseGate * 1.1, Math.max(350.0,
                    Math.max(echoBaseline * 1.2, echoBaseline + 150.0)));
        }
        return Math.max(noiseGate * 1.2, Math.max(1800.0,
                Math.max(echoBaseline * 1.5, echoBaseline + 450.0)));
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

    /**
     * Cheap PCM screen for very low-frequency, fan-like rumble. Not a speaker identifier
     * or a full VAD. Keep quiet speech eligible; ASR, not volume, confirms activity.
     */
    public static boolean hasSpeechBandEnergy(byte[] pcm, int length) {
        int limit = Math.min(pcm.length, length) & ~1;
        if (limit < 4) return false;
        long abs = 0, delta = 0;
        int prev = (short) ((pcm[0] & 255) | (pcm[1] << 8));
        for (int i = 2; i < limit; i += 2) {
            int sample = (short) ((pcm[i] & 255) | (pcm[i + 1] << 8));
            abs += Math.abs(sample);
            delta += Math.abs(sample - prev);
            prev = sample;
        }
        return abs > 0 && delta * 1000 >= abs * 32;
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
