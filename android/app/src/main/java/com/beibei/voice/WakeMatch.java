package com.beibei.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Khớp từ khóa gọi "Ly Ly" / "Ly Ly ơi".
 * Vosk ngữ pháp giới hạn hay trả "ly ly [unk]", "lyly", hoặc điểm n-best không nằm trong 0..1.
 * Những dạng đó vẫn là câu gọi tên thật, không được loại.
 */
public final class WakeMatch {
    private static final Pattern WAKE_EXACT = Pattern.compile(
            "^(?:lyly|lili|lýlý|lìlì|lỵlỵ|(?:ly|li|lý|lì|lỵ)\\s+(?:ly|li|lý|lì|lỵ))(?:\\s+(?:ơi|oi))?$");
    private static final Pattern WAKE_INSIDE = Pattern.compile(
            "(?:ly|li|lý|lì|lỵ)\\s+(?:ly|li|lý|lì|lỵ)(?:\\s+(?:ơi|oi))?");
    private static final Pattern TEXT_FIELD = Pattern.compile("\"text\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern CONF_FIELD = Pattern.compile("\"confidence\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern WORD_CONF = Pattern.compile("\"conf\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern FLAT_OBJECT = Pattern.compile("\\{[^{}]*\\}");
    private static final Pattern DECIMAL_COMMA = Pattern.compile("(:\\s*)(-?\\d+),(\\d+)");

    private WakeMatch() {}

    /**
     * @param partial true khi mới là kết quả tạm (không có confidence)
     * @param confidence NaN nếu bộ nhận diện không kèm điểm. Điểm n-best của Vosk
     *                   là likelihood (âm hoặc hàng chục–hàng trăm), không phải xác suất 0..1.
     */
    public static boolean accept(String text, boolean partial, double confidence) {
        String t = normalize(text);
        if (t.isEmpty()) return false;
        boolean exact = WAKE_EXACT.matcher(t).matches();
        if (partial) return exact || WAKE_INSIDE.matcher(t).find();
        boolean inside = WAKE_INSIDE.matcher(t).find();
        if (!exact && !inside) return false;
        if (probabilityRejects(confidence)) return false;
        if (Double.isNaN(confidence)) return exact;
        return true;
    }

    /**
     * Kết quả cuối của Vosk, kể cả JSON hỏng vì dấu phẩy thập phân theo locale vi.
     * Không dùng org.json: bản android.jar khi chạy unit test chỉ là stub.
     */
    public static boolean acceptResultJson(String resultJson) {
        if (resultJson == null || resultJson.isEmpty()) return false;
        String json = repairDecimalCommas(resultJson);
        if (json.contains("\"alternatives\"")) {
            String flat = stripObjectsWithoutText(json);
            Matcher blocks = FLAT_OBJECT.matcher(flat);
            boolean sawText = false;
            while (blocks.find()) {
                String block = blocks.group();
                Matcher tm = TEXT_FIELD.matcher(block);
                if (!tm.find()) continue;
                sawText = true;
                if (accept(tm.group(1), false, confidenceIn(block))) return true;
            }
            if (sawText) return false;
        }
        Matcher tm = TEXT_FIELD.matcher(json);
        String text = tm.find() ? tm.group(1) : "";
        return accept(text, false, minWordConfidence(json));
    }

    /** Strict primary hypothesis for local commands: no unknown filler, no alternative alone. */
    static String primaryControlText(String resultJson) {
        if (resultJson == null || resultJson.isEmpty()) return "";
        String json = repairDecimalCommas(resultJson);
        if (json.contains("\"alternatives\"")) {
            Matcher blocks = FLAT_OBJECT.matcher(stripObjectsWithoutText(json));
            while (blocks.find()) {
                String block = blocks.group();
                Matcher tm = TEXT_FIELD.matcher(block);
                if (tm.find()) return validControlText(tm.group(1), confidenceIn(block));
            }
            return "";
        }
        Matcher tm = TEXT_FIELD.matcher(json);
        return tm.find() ? validControlText(tm.group(1), minWordConfidence(json)) : "";
    }

    private static String validControlText(String raw, double confidence) {
        if (raw.contains("[unk]") || raw.contains("<unk>") || probabilityRejects(confidence)) return "";
        return normalize(raw);
    }

    /** In standby never wake on a request to stay silent or an alternative alone. */
    public static boolean acceptStandbyResult(String json) {
        if (json == null || json.isEmpty()) return false;
        String repaired = repairDecimalCommas(json);
        if (repaired.contains("\"alternatives\"")) {
            Matcher blocks = FLAT_OBJECT.matcher(stripObjectsWithoutText(repaired));
            while (blocks.find()) {
                String block = blocks.group();
                Matcher tm = TEXT_FIELD.matcher(block);
                if (tm.find()) return exactWake(tm.group(1), confidenceIn(block));
            }
            return false;
        }
        Matcher tm = TEXT_FIELD.matcher(repaired);
        return tm.find() && exactWake(tm.group(1), minWordConfidence(repaired));
    }

    private static boolean exactWake(String text, double confidence) {
        return WAKE_EXACT.matcher(normalize(text)).matches() && !probabilityRejects(confidence);
    }

    /**
     * Lấy tất cả chuỗi text từ kết quả cuối của Vosk, hỗ trợ cả định dạng n-best
     * ("alternatives") lẫn định dạng phẳng ("text") và sửa lỗi dấu phẩy thập phân.
     */
    public static List<String> extractTexts(String resultJson) {
        List<String> out = new ArrayList<>();
        if (resultJson == null || resultJson.isEmpty()) return out;
        String json = repairDecimalCommas(resultJson);
        if (json.contains("\"alternatives\"")) {
            String flat = stripObjectsWithoutText(json);
            Matcher blocks = FLAT_OBJECT.matcher(flat);
            while (blocks.find()) {
                Matcher tm = TEXT_FIELD.matcher(blocks.group());
                if (tm.find()) {
                    String t = normalize(tm.group(1));
                    if (!t.isEmpty() && !out.contains(t)) out.add(t);
                }
            }
            if (!out.isEmpty()) return out;
        }
        Matcher tm = TEXT_FIELD.matcher(json);
        if (tm.find()) {
            String t = normalize(tm.group(1));
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Bỏ object con (thời điểm từng từ) để object phương án còn phẳng. */
    private static String stripObjectsWithoutText(String json) {
        String cur = json;
        String prev;
        do {
            prev = cur;
            Matcher m = FLAT_OBJECT.matcher(cur);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String block = m.group();
                if (block.contains("\"text\"")) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(block));
                } else {
                    m.appendReplacement(sb, "");
                }
            }
            m.appendTail(sb);
            cur = sb.toString();
        } while (!cur.equals(prev));
        return cur;
    }

    private static double confidenceIn(String block) {
        Matcher cm = CONF_FIELD.matcher(block);
        if (!cm.find()) return Double.NaN;
        try {
            return Double.parseDouble(cm.group(1));
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static double minWordConfidence(String json) {
        Matcher wc = WORD_CONF.matcher(json);
        double min = 1;
        boolean any = false;
        while (wc.find()) {
            try {
                any = true;
                min = Math.min(min, Double.parseDouble(wc.group(1)));
            } catch (NumberFormatException ignored) { }
        }
        return any ? min : Double.NaN;
    }

    static String normalize(String text) {
        if (text == null) return "";
        String t = text.trim().toLowerCase(new Locale("vi", "VN"));
        if (t.isEmpty()) return "";
        t = t.replace("[unk]", " ").replace("<unk>", " ");
        StringBuilder sb = new StringBuilder(t.length());
        boolean space = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!space && sb.length() > 0) {
                    sb.append(' ');
                    space = true;
                }
            } else {
                sb.append(c);
                space = false;
            }
        }
        int n = sb.length();
        if (n > 0 && sb.charAt(n - 1) == ' ') sb.setLength(n - 1);
        return sb.toString();
    }

    /** Chỉ xác suất 0..1 mới so với ngưỡng. Likelihood của n-best thì bỏ qua ngưỡng. */
    static boolean probabilityRejects(double confidence) {
        if (Double.isNaN(confidence) || confidence < 0.0 || confidence > 1.0) return false;
        return confidence < ScheduleMath.WAKE_MIN_CONFIDENCE;
    }

    static String repairDecimalCommas(String json) {
        return DECIMAL_COMMA.matcher(json).replaceAll("$1$2.$3");
    }

}
