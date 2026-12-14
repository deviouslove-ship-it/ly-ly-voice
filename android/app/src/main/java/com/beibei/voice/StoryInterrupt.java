package com.beibei.voice;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Lệnh theo toàn câu, không kích hoạt vì một từ nằm giữa lời hỏi. */
public final class StoryInterrupt {
    private static final String WAKE = "(?:lyly|lili|(?:ly|li|lý|lì|lỵ)\\s+(?:ly|li|lý|lì|lỵ))(?:\\s+(?:ơi|oi))?";
    private static final String PREFIX = "(?:(?:" + WAKE + ")\\s+)?(?:(?:xin|em|chị)\\s+)?";
    private static final String SUFFIX = "(?:\\s+(?:đi|nhé|nè|nào|ạ|giúp anh|giúp em))?";
    private static final Pattern STOP = Pattern.compile(PREFIX
            + "(?:tạm dừng|tạm ngừng|dừng(?: lại| kể(?: chuyện)?| nói| ngay)?"
            + "|ngừng(?: nói| kể(?: chuyện)?| lại)?|thôi|im(?: lặng| ngay)?)" + SUFFIX);
    private static final Pattern END = Pattern.compile(PREFIX
            + "(?:tạm biệt(?: em| chị| ly ly)?|kết thúc (?:cuộc )?trò chuyện"
            + "|không cần nữa)" + SUFFIX);
    private static final Pattern RESUME = Pattern.compile(PREFIX
            + "(?:thôi nhé )?kể tiếp(?: (?:câu chuyện|chuyện|truyện))?" + SUFFIX);
    private static final Pattern START = Pattern.compile(PREFIX
            + "(?:kể chuyện|đọc truyện|kể một câu chuyện)(?: .*)?");

    private StoryInterrupt() {}

    public static String normalize(String text) {
        if (text == null) return "";
        String t = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace("[unk]", " ");
        return t.replaceAll("[^\\p{L}\\p{N}\\s]+", " ").replaceAll("\\s+", " ").trim();
    }

    public static boolean haltPhrase(String text) {
        return STOP.matcher(normalize(text)).matches();
    }

    public static boolean endPhrase(String text) {
        return END.matcher(normalize(text)).matches();
    }

    public static boolean resumePhrase(String text) {
        return RESUME.matcher(normalize(text)).matches();
    }

    public static boolean startPhrase(String text) {
        return START.matcher(normalize(text)).matches();
    }
}
