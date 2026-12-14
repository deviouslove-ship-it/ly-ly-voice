package com.beibei.voice;

/** Quyết định nhận AudioRecord đã mở ở 16 kHz. Tách riêng để kiểm thử không cần máy. */
public final class CaptureChecks {
    private CaptureChecks() {}

    /**
     * Samsung Galaxy M21 (One UI) hay báo getSampleRate() = 0 trước startRecording,
     * hoặc 44100/48000 dù buffer PCM vẫn là 16 kHz vừa xin. Loại các giá trị đó
     * làm micro không bao giờ mở và luồng nghe đứng im.
     * Chỉ từ chối mã lỗi âm (ERROR_BAD_VALUE / ERROR_INVALID_OPERATION).
     */
    public static boolean reportedRateUsable(int reportedRate) {
        return reportedRate >= 0;
    }

    /**
     * Cao độ phải dùng cùng tốc độ với byte PCM mà Vosk và Gemini đang đọc
     * (tốc độ đã xin, 16 kHz). Galaxy M21 hay báo getSampleRate() = 0 hoặc
     * 44100/48000 dù read() vẫn trả luồng đã xin. Tin báo cáo chỉ khi nó trùng
     * tốc độ đã xin. Lệch thì tính theo tốc độ đã xin — nếu chia lag của luồng
     * 16 kHz cho 48000, giọng trẻ ~320 Hz thành ~107 Hz và bị gọi là anh.
     */
    public static int pcmRateForPitch(int requestedRate, int reportedRate) {
        if (requestedRate > 0 && reportedRate == requestedRate) return requestedRate;
        if (requestedRate > 0) return requestedRate;
        return reportedRate > 0 ? reportedRate : 16000;
    }
}
