package com.beibei.voice;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Đặt báo thức chính xác cho từng lời nhắc; mất mạng vẫn nhắc đúng giờ. */
public class Alarms {
    public static boolean canExact(Context c) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    public static void schedule(Context c, Db.Reminder r) {
        scheduleAt(c, r.id, r.triggerAt, false);
    }

    public static void scheduleAt(Context c, long reminderId, long triggerAt, boolean snooze) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        // Chống vòng lặp: không đặt báo thức vào quá khứ (Android sẽ bắn ngay lập tức).
        long now = System.currentTimeMillis();
        if (triggerAt <= now) triggerAt = now + 60 * 1000L;
        PendingIntent pi = pending(c, reminderId, snooze);
        try {
            if (canExact(c)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                // Chưa cấp exact alarm: setAlarmClock vẫn chính xác và xuyên chế độ
                // ngủ sâu của Samsung, tránh nhắc bị dời giờ im lặng.
                Intent show = new Intent(c, MainActivity.class);
                PendingIntent showPi = PendingIntent.getActivity(c, 77, show,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showPi), pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        }
    }

    public static void cancel(Context c, long reminderId) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pending(c, reminderId, false));
            am.cancel(pending(c, reminderId, true));
        }
    }

    private static PendingIntent pending(Context c, long reminderId, boolean snooze) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.putExtra("reminder_id", reminderId);
        i.putExtra("snooze", snooze);
        int code = (int) (reminderId * 2 + (snooze ? 1 : 0));
        return PendingIntent.getBroadcast(c, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Đặt lại toàn bộ lịch đang bật (sau khi khởi động lại máy hoặc mở app). */
    public static void rescheduleAll(Context c) {
        long now = System.currentTimeMillis();
        android.content.SharedPreferences p =
                c.getSharedPreferences("beibei", Context.MODE_PRIVATE);
        for (Db.Reminder r : Db.get(c).listReminders(true)) {
            long snoozeUntil = p.getLong("snooze_until_" + r.id, 0);
            if (snoozeUntil > now) {
                scheduleAt(c, r.id, snoozeUntil, true);
                continue;
            }
            long t = r.triggerAt;
            // Dữ liệu hỏng (giờ vô lý) thì tắt lịch, không lặp vô hạn.
            if (t < 1577836800000L || t > now + 366L * 24 * 3600 * 1000) {
                Db.get(c).updateTrigger(r.id, t, false);
                continue;
            }
            if (t <= now) {
                if (r.repeatDaily) {
                    int guard = 0;
                    while (t <= now && guard++ < 400) t += 24L * 60 * 60 * 1000;
                    Db.get(c).updateTrigger(r.id, t, true);
                    r.triggerAt = t;
                } else if (now - t < 30 * 60 * 1000L) {
                    // Mới qua giờ dưới 30 phút (máy tắt): nhắc bù một lần duy nhất.
                    t = now + 5000;
                    Db.get(c).updateTrigger(r.id, t, true);
                } else {
                    // Qua giờ lâu: tắt, không bắn nhắc dồn gây vòng lặp.
                    Db.get(c).updateTrigger(r.id, t, false);
                    continue;
                }
            }
            scheduleAt(c, r.id, t, false);
        }
    }
}
