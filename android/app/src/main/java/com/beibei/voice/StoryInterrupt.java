package com.beibei.voice;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Lệnh theo toàn câu, không kích hoạt vì một từ nằm giữa lời hỏi. */
public final class StoryInterrupt {
    private static final String WAKE = "(?:lyly|lili|(?:ly|li|lý|lì|lỵ)\\s+(?:ly|li|lý|lì|lỵ))(?:\\s+(?:ơi|oi))?";
    private static final String PREFIX = "(?:(?:" + WAKE + ")\\s+)?(?:(?:xin|hãy|em|chị|ơi)\\s+)*";
    private static final String SUFFIX = "(?:\\s+(?:đi|nhé|nè|nào|ạ|em|chị|em ơi|chị ơi|giúp anh|giúp em|giúp chị)){0,2}";
    private static final Pattern STOP = Pattern.compile(PREFIX
            + "(?:tạm dừng|tạm ngừng|dừng(?: lại| kể(?: chuyện)?| nói| ngay)?"
            + "|ngừng(?: nói| kể(?: chuyện)?| lại)?|đừng kể(?: chuyện)?(?: nữa| tiếp)?|thôi(?: không nghe nữa| không kể nữa)?|im(?: lặng| ngay)?)" + SUFFIX);
    private static final Pattern QUIET = Pattern.compile(PREFIX
            + "(?:im lặng|giữ trật tự|yên lặng|giữ im lặng|đừng nói nữa|đừng nói tiếp)" + SUFFIX);
    private static final Pattern END = Pattern.compile(PREFIX
            + "(?:tạm biệt(?: em| chị| ly ly)?|kết thúc (?:cuộc )?trò chuyện"
            + "|không cần nữa)" + SUFFIX);
    private static final Pattern RESUME = Pattern.compile(PREFIX
            + "(?:thôi nhé )?kể tiếp(?: (?:câu chuyện|chuyện|truyện))?" + SUFFIX);
    private static final String STORY_OBJECT = "(?:một )?(?:câu )?(?:chuyện|truyện)";
    private static final Pattern START = Pattern.compile(PREFIX
            + "(?:(?:có thể |nhờ em )?(?:kể(?:(?: cho)? (?:anh|chị|bé|em|con|mọi người)(?: nghe)?)? "
            + STORY_OBJECT + "|đọc truyện)"
            + "|(?:(?:anh|chị|em|bé|con|mình|tôi) )?(?:muốn|thích) "
            + "(?:nghe (?:(?:em|chị) )?(?:kể )?|(?:em|chị) kể )" + STORY_OBJECT + ")(?: .*)?");

    /** Local command recognition uses only an exact final control, not partial ASR. */
    enum Directive { NONE, HALT, QUIET, WAKE }

    static Directive localDirective(String text) {
        String t = normalize(text);
        if (t.isEmpty()) return Directive.NONE;
        if (quietPhrase(t)) return Directive.QUIET;
        if (("dừng".equals(t) || "ngừng".equals(t) || t.contains(" ")) && haltPhrase(t)) return Directive.HALT;
        if (WakeMatch.accept(t, false, Double.NaN)) return Directive.WAKE;
        return Directive.NONE;
    }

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

    public static boolean quietPhrase(String text) {
        return QUIET.matcher(normalize(text)).matches();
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
