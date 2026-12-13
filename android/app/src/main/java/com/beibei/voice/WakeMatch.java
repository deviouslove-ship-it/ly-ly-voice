package com.beibei.voice;

import java.util.Locale;
import java.util.regex.Pattern;

/** Khớp từ khóa gọi "Ly Ly" / "Ly Ly ơi", có ngưỡng tin cậy khi Vosk cung cấp. */
public final class WakeMatch {
    private static final Pattern WAKE_WITH_OI = Pattern.compile(
            "(ly|li|lý|lì|lỵ)\\s+(ly|li|lý|lì|lỵ)(\\s+(ơi|oi))?");
    private static final Pattern WAKE_EXACT = Pattern.compile(
            "^(ly|li|lý|lì|lỵ)\\s+(ly|li|lý|lì|lỵ)(\\s+(ơi|oi))?$");

    private WakeMatch() {}

    /**
     * @param partial true khi mới là kết quả tạm (không có confidence)
     * @param confidence NaN nếu bộ nhận diện không kèm điểm
     */
    public static boolean accept(String text, boolean partial, double confidence) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(new Locale("vi", "VN"));
        if (t.isEmpty()) return false;
        if (partial) return WAKE_EXACT.matcher(t).matches();
        boolean exact = WAKE_EXACT.matcher(t).matches();
        boolean inside = WAKE_WITH_OI.matcher(t).find();
        if (!exact && !inside) return false;
        if (!Double.isNaN(confidence) && confidence < ScheduleMath.WAKE_MIN_CONFIDENCE) return false;
        if (Double.isNaN(confidence)) return exact;
        return true;
    }
}
