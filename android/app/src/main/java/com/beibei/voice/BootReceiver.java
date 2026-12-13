package com.beibei.voice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        Alarms.rescheduleAll(c);
        SharedPreferences p = c.getSharedPreferences("beibei", Context.MODE_PRIVATE);
        if (p.getBoolean("listening_enabled", false)) {
            Intent s = new Intent(c, VoiceService.class);
            s.setAction(VoiceService.ACTION_START_LISTEN);
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
                else c.startService(s);
            } catch (Exception e) {
                // Android có thể chặn mở micro từ nền sau khởi động: báo anh bấm một lần.
                VoiceService.postTapToStartNotification(c,
                        "Máy vừa khởi động lại — bấm để bật lại Ly Ly");
            }
        }
    }
}
