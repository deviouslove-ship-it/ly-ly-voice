package com.beibei.voice;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Lệnh ngắt câu chuyện nghe trên máy trong lúc Ly Ly đang nói.
 * Khớp theo từ, không phải chuỗi con: "chim" không phải "im", "đừng" không phải "dừng".
 */
public final class StoryInterrupt {
    public static final String HALT_NOTICE =
            "(Người nghe vừa ngắt lời hoặc bảo dừng. Dừng phát và dừng kể ngay, không nói nốt câu chuyện. "
                    + "Chỉ kể tiếp khi họ nói rõ \"kể tiếp\". Không đọc câu này thành tiếng.)";

    private static final Pattern HALT = Pattern.compile(
            "(?:^|\\s)(?:"
                    + "tạm\\s+dừng"
                    + "|tạm\\s+ngừng"
                    + "|dừng(?:\\s+(?:lại|đi|kể|nói|ngay))?"
                    + "|ngừng(?:\\s+(?:nói|kể|lại))?"
                    + "|thôi(?:\\s+(?:nhé|đi|nè|nào))?"
                    + "|im(?:\\s+(?:đi|lặng|ngay))?"
                    + "|lyly|lili"
                    + "|(?:ly|li|lý|lì|lỵ)\\s+(?:ly|li|lý|lì|lỵ)(?:\\s+(?:ơi|oi))?"
                    + ")(?:\\s|$)");
    private static final Pattern RESUME = Pattern.compile("(?:^|\\s)kể\\s+tiếp(?:\\s|$)");

    private StoryInterrupt() {}

    public static String normalize(String text) {
        if (text == null) return "";
        String t = text.toLowerCase(Locale.ROOT).replace("[unk]", " ");
        t = t.replaceAll("[^\\p{L}\\p{N}\\s]+", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    public static boolean haltPhrase(String text) {
        String t = normalize(text);
        if (t.isEmpty()) return false;
        return HALT.matcher(t).find();
    }

    public static boolean resumePhrase(String text) {
        String t = normalize(text);
        if (t.isEmpty()) return false;
        return RESUME.matcher(t).find();
    }
}
