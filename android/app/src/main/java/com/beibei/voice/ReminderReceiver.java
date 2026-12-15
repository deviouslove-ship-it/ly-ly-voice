package com.beibei.voice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        Intent s = new Intent(c, VoiceService.class);
        s.setAction(VoiceService.ACTION_REMIND);
        s.putExtra("reminder_id", intent.getLongExtra("reminder_id", -1));
        s.putExtra("snooze", intent.getBooleanExtra("snooze", false));
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Exception e) {
            VoiceService.postTapToStartNotification(c, "Không phát được lời nhắc — bấm mở Ly Ly để xem lịch");
        }
    }
}
