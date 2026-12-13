package com.beibei.voice;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Quyết định lịch thuần (không đụng AlarmManager) để kiểm thử rollover,
 * cửa sổ bù giờ, và lệnh xóa từ Vercel trên JVM.
 */
public final class ScheduleMath {
    /** 2020-01-01T00:00:00Z. Mốc sớm hơn coi là dữ liệu hỏng. */
    public static final long EARLIEST_VALID_MS = 1577836800000L;
    public static final long DAY_MS = 24L * 60 * 60 * 1000L;
    /** Nhắc bù nếu vừa lỡ dưới 30 phút (máy tắt hoặc sync kịp lúc giao). */
    public static final long MAKEUP_WINDOW_MS = 30L * 60 * 1000L;
    /**
     * Lịch hằng ngày vừa qua dưới 90 giây thì giữ mốc hôm nay, để một vòng
     * đồng bộ không thay PendingIntent trước khi AlarmManager kịp giao.
     */
    public static final long DELIVERY_GRACE_MS = 90L * 1000L;
    /** Khoảng tám năm. Xa hơn thì tắt lịch thay vì vòng lặp báo thức. */
    public static final long MAX_CATCHUP_STEPS = 366L * 8L;
    public static final int MAX_SNOOZES = 6;
    public static final double WAKE_MIN_CONFIDENCE = 0.6;
    private static final TimeZone VIETNAM = TimeZone.getTimeZone("Asia/Ho_Chi_Minh");

    private ScheduleMath() {}

    /**
     * Mốc của một lịch kéo từ Vercel, múi Asia/Ho_Chi_Minh.
     * "daily" lặp theo giờ và bỏ qua date. Một lần (thiếu repeat, "once",
     * hoặc bất kỳ giá trị nào khác "daily") nếu có date YYYY-MM-DD thì đặt
     * đúng ngày đó, không rơi về hôm nay. Không có date thì lấy hôm nay.
     * Trả -1 khi giờ/ngày hỏng, hoặc một lần đã qua quá cửa sổ bù.
     */
    public static long vercelTriggerAt(String repeat, String date, int hour, int minute, long nowMs) {
        if (!validClock(hour, minute) || nowMs < EARLIEST_VALID_MS) return -1L;
        boolean daily = isDailyRepeat(repeat);
        String day = date == null ? "" : date.trim();
        int year;
        int month;
        int dayOfMonth;
        if (!daily && day.matches("\\d{4}-\\d{2}-\\d{2}")) {
            String[] ymd = day.split("-");
            year = Integer.parseInt(ymd[0]);
            month = Integer.parseInt(ymd[1]);
            dayOfMonth = Integer.parseInt(ymd[2]);
        } else {
            Calendar today = Calendar.getInstance(VIETNAM);
            today.setTimeInMillis(nowMs);
            year = today.get(Calendar.YEAR);
            month = today.get(Calendar.MONTH) + 1;
            dayOfMonth = today.get(Calendar.DAY_OF_MONTH);
        }
        long at = atVietnam(year, month, dayOfMonth, hour, minute);
        if (at < 0) return -1L;
        if (daily) return managedDailyTrigger(at, nowMs);
        if (at <= nowMs && !shouldMakeup(at, nowMs)) return -1L;
        return at;
    }

    /** Giờ tường Việt Nam. clear() trước khi set để ngày không bị kẹt ở hôm nay. */
    private static long atVietnam(int year, int month, int day, int hour, int minute) {
        if (month < 1 || month > 12 || day < 1 || day > 31) return -1L;
        Calendar cal = Calendar.getInstance(VIETNAM);
        cal.setLenient(false);
        cal.clear();
        cal.setTimeZone(VIETNAM);
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month - 1);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        try {
            long ms = cal.getTimeInMillis();
            if (cal.get(Calendar.YEAR) != year
                    || cal.get(Calendar.MONTH) != month - 1
                    || cal.get(Calendar.DAY_OF_MONTH) != day
                    || cal.get(Calendar.HOUR_OF_DAY) != hour
                    || cal.get(Calendar.MINUTE) != minute) {
                return -1L;
            }
            return ms;
        } catch (IllegalArgumentException bad) {
            return -1L;
        }
    }

    public static boolean validClock(int hour, int minute) {
        return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
    }

    /** Chỉ chuỗi "daily" mới lặp. Thiếu trường hoặc "once" là một lần. */
    public static boolean isDailyRepeat(String repeatField) {
        return "daily".equals(repeatField);
    }

    /**
     * Lần hằng ngày kế tiếp, luôn sau {@code now}, giữ nguyên giờ bằng cách
     * cộng nguyên số ngày. Trả -1 khi mốc hỏng hoặc quá xa.
     */
    public static long nextDaily(long triggerAt, long now) {
        if (triggerAt < EARLIEST_VALID_MS) return -1;
        if (triggerAt > now + 366L * DAY_MS) return -1;
        if (triggerAt > now) return triggerAt;
        long steps = (now - triggerAt) / DAY_MS + 1;
        if (steps <= 0 || steps > MAX_CATCHUP_STEPS) return -1;
        long next = triggerAt + steps * DAY_MS;
        if (next <= now) return -1;
        return next;
    }

    /**
     * Mốc lưu cho lịch hằng ngày kéo từ Vercel (đã là HH:mm của hôm nay).
     * Trong cửa sổ giao thì giữ hôm nay, kể cả khi vừa lố vài giây.
     */
    public static long managedDailyTrigger(long todayAt, long now) {
        if (todayAt < EARLIEST_VALID_MS) return -1;
        if (todayAt > now) return todayAt;
        if (now - todayAt <= DELIVERY_GRACE_MS) return todayAt;
        return nextDaily(todayAt, now);
    }

    /**
     * Lịch một lần. Tương lai giữ nguyên. Vừa qua trong vòng một ngày
     * (ví dụ nói "7 giờ 20" sau 7 giờ 20) thì sang đúng giờ ngày hôm sau.
     * Cũ hơn một ngày trả -1.
     */
    public static long normalizeOneShot(long at, long now) {
        if (at < EARLIEST_VALID_MS) return -1;
        if (at > now + 366L * DAY_MS) return -1;
        if (at > now) return at;
        if (now - at <= 2_000L) return at;
        if (now - at < DAY_MS) {
            long rolled = at + DAY_MS;
            return rolled > now ? rolled : -1;
        }
        return -1;
    }

    public static boolean shouldMakeup(long triggerAt, long now) {
        return triggerAt <= now && now - triggerAt < MAKEUP_WINDOW_MS;
    }

    /**
     * Mốc đưa vào AlarmManager. Quá khứ xa trả -1 (không đặt báo thức +60 giây
     * rồi lặp). Quá khứ trong cửa sổ giao thì rung 1,5 giây nữa.
     */
    public static long alarmDeliveryTime(long triggerAt, long now) {
        if (triggerAt > now) return triggerAt;
        if (now - triggerAt <= DELIVERY_GRACE_MS) return now + 1_500L;
        return -1;
    }

    /**
     * Lệnh xóa theo từ khóa chỉ áp lên lịch Vercel (có external id).
     * Lịch đặt bằng giọng nói không có external id nên không bị xóa.
     */
    public static boolean shouldApplyDeleteKeyword(String externalId, String title, String keyword) {
        if (externalId == null || externalId.isEmpty()) return false;
        if (title == null || keyword == null) return false;
        String kw = keyword.trim().toLowerCase(new Locale("vi", "VN"));
        if (kw.isEmpty()) return false;
        return title.toLowerCase(new Locale("vi", "VN")).contains(kw);
    }

    /** Mã PendingIntent ổn định trên long, snooze và lịch gốc không trùng nhau. */
    public static int alarmRequestCode(long reminderId, boolean snooze) {
        long mixed = (reminderId << 1) | (snooze ? 1L : 0L);
        long folded = mixed ^ (mixed >>> 32);
        return (int) folded;
    }
}
