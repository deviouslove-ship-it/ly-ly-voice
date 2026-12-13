package com.beibei.voice;

/** Ngưỡng gửi tiếng vào Gemini Live: vọng loa, ngắt lời, và đồng hồ im lặng. */
public final class AudioGate {
    private AudioGate() {}

    public static double noiseGate(double noiseFloor) {
        return Math.max(260.0, noiseFloor * 2.4);
    }

    /**
     * True khi khung này phải thay bằng im lặng trước khi gửi lên Gemini.
     * Tiếng người đang chen (bargeFrames &gt; 0) được gửi nguyên, không cắt mất đầu câu.
     */
    public static boolean replaceWithSilence(boolean modelSpeaking, boolean suppressModelAudio,
                                            int bargeFrames, double rms, double echoBaseline,
                                            double gate) {
        if (modelSpeaking && !suppressModelAudio && bargeFrames > 0) return false;
        if (modelSpeaking && !suppressModelAudio) {
            double echoCut = Math.max(gate, echoBaseline * 1.8);
            return rms < echoCut;
        }
        return rms < gate;
    }

    /** Chỉ gia hạn phiên khi Ly Ly đang phát hoặc khi thực sự gửi tiếng người. */
    public static boolean refreshIdle(boolean modelAudible, boolean sentRealAudio) {
        return modelAudible || sentRealAudio;
    }
}
