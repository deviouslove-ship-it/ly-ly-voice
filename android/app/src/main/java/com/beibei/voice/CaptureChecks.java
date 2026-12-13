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
}
