package com.beibei.voice;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Giao diện Ly Ly — "phòng tối, một khuôn mặt sáng": máy để cố định, màn hình
 * tối tránh lưu ảnh AMOLED, điểm sáng duy nhất là khuôn mặt chibi tóc hồng
 * pastel (mẫu anh đã chọn). Còn lại yên tĩnh: nền mận đen, chữ kem ấm, một
 * màu nhấn hồng phấn, xanh bạc hà chỉ cho trạng thái.
 * Thang khoảng cách 4/8/12/16/24/32dp, chạm tối thiểu 48dp, bo góc đồng tâm
 * thẻ 28dp / phần tử trong 20dp, viền 1px cho cấu trúc, không gradient,
 * không emoji làm nhãn, chữ 28/20/16/14 dòng 1.45.
 */
public class MainActivity extends Activity {
    private static final String BG = "#171019";
    private static final String CARD = "#221826";
    private static final String CARD_LINE = "#3A2B3F";
    private static final String INK = "#F6EDF2";
    private static final String INK_SOFT = "#C9B4C4";
    private static final String ROSE = "#F27CA7";
    private static final String ROSE_DEEP = "#D94F82";
    private static final String MINT = "#7FE3C3";
    private static final String CHIP = "#2C1F30";
    private static final String CHIP_LINE = "#46334A";

    private SharedPreferences prefs;
    private TextView statusView, transcriptView, remindersView, logView;
    private EditText urlInput, secretInput;
    private BroadcastReceiver receiver;

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("beibei", MODE_PRIVATE);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 0.12f;
        getWindow().setAttributes(lp);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor(BG));
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(40));
        scroll.addView(root);

        LinearLayout hero = card();
        FaceView facePreview = new FaceView(this, FaceView.MODE_PREVIEW);
        hero.addView(facePreview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(300)));
        TextView name = text("Ly Ly", 28, INK, true);
        name.setGravity(Gravity.CENTER);
        hero.addView(name);
        TextView hint = text("Gọi “Ly Ly” hoặc “Ly Ly ơi” để trò chuyện.\n"
                + "Đang nói mà anh chen vào, em dừng ngay để nghe.", 14, INK_SOFT, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(16), dp(4), dp(16), dp(8));
        hero.addView(hint);
        statusView = text("", 16, MINT, true);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(16), dp(4), dp(16), dp(2));
        hero.addView(statusView);
        transcriptView = text("", 14, INK_SOFT, false);
        transcriptView.setGravity(Gravity.CENTER);
        transcriptView.setPadding(dp(16), 0, dp(16), dp(12));
        hero.addView(transcriptView);
        root.addView(hero);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(16), 0, 0);
        Button startBtn = primaryBtn("Bật nghe gọi tên");
        startBtn.setOnClickListener(v -> {
            if (!hasMic()) { requestMic(); return; }
            startServiceAction(VoiceService.ACTION_START_LISTEN);
            toast("Em bắt đầu nghe rồi ạ");
        });
        Button stopBtn = quietBtn("Dừng nghe");
        stopBtn.setOnClickListener(v -> startServiceAction(VoiceService.ACTION_STOP));
        actions.addView(startBtn, weightLp(0, 0, dp(6), 0));
        actions.addView(stopBtn, weightLp(dp(6), 0, 0, 0));
        root.addView(actions);
        Button talkBtn = quietBtn("Nói chuyện ngay, không cần gọi tên");
        talkBtn.setOnClickListener(v -> {
            if (!hasMic()) { requestMic(); return; }
            startServiceAction(VoiceService.ACTION_START_LISTEN);
            startServiceAction(VoiceService.ACTION_TALK);
        });
        root.addView(talkBtn, fullLp(0, dp(12), 0, 0));

        root.addView(section("Giọng của Ly Ly"));
        root.addView(note("Bấm chọn là áp dụng ngay lần gọi tới. "
                + "Hoặc nói với Ly Ly: “đổi giọng mẫu số 3”."));
        String[] voiceNames = {"Leda", "Aoede", "Kore", "Autonoe", "Laomedeia",
                "Callirrhoe", "Erinome", "Achernar", "Sulafat", "Vindemiatrix"};
        String[] voiceDesc = {"trẻ trung, trong trẻo", "nhẹ nhàng, bay bổng",
                "chắc chắn, rõ ràng", "sáng và tươi", "sôi nổi, vui nhộn",
                "thoải mái, dễ gần", "trong và rõ chữ", "mềm mại, dịu dàng",
                "ấm áp, thân thiện", "nhẹ nhàng, hiền hòa"};
        String currentVoice = prefs.getString("voice_name", "Callirrhoe");
        for (int i = 0; i < voiceNames.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(voiceChip(i + 1, voiceNames[i], voiceDesc[i],
                    voiceNames[i].equals(currentVoice)), weightLp(0, dp(6), dp(6), 0));
            row.addView(voiceChip(i + 2, voiceNames[i + 1], voiceDesc[i + 1],
                    voiceNames[i + 1].equals(currentVoice)), weightLp(dp(6), dp(6), 0, 0));
            root.addView(row);
        }

        root.addView(section("Micro thu tiếng"));
        root.addView(note(VoiceService.micInfo
                + ". Loa phát qua Bluetooth vẫn giữ nguyên; micro thu riêng để Ly Ly nghe rõ."));
        String[][] micOptions = {
                {"auto", "Tự động", "Ưu tiên mic USB rời, rồi mic có dây"},
                {"usb", "Mic USB / không dây USB-C", "Tốt nhất khi đặt mic gần chỗ ngồi"},
                {"wired", "Mic có dây 3.5mm", "Cắm thẳng vào máy"},
                {"builtin", "Micro của máy M21", "Đặt máy gần chỗ anh ngồi"},
                {"bluetooth", "Micro Bluetooth", "Tiện nhưng tiếng mỏng hơn"},
        };
        String currentMic = prefs.getString("mic_pref", "auto");
        LinearLayout micCard = card();
        for (String[] opt : micOptions) {
            micCard.addView(optionRow(opt[1], opt[2], opt[0].equals(currentMic), v -> {
                prefs.edit().putString("mic_pref", opt[0]).apply();
                toast("Đã chọn " + opt[1] + ". Anh bấm Dừng nghe rồi Bật nghe lại giúp em");
                recreate();
            }));
        }
        root.addView(micCard);

        root.addView(section("Lịch nhắc"));
        root.addView(note("Tự đồng bộ từ Vercel mỗi 15 phút. Anh cứ dặn Bei Bei, "
                + "hoặc gọi Ly Ly rồi nói “đặt nhắc…”."));
        LinearLayout remCard = card();
        remindersView = text("", 16, INK, false);
        remindersView.setPadding(dp(16), dp(12), dp(16), dp(12));
        remCard.addView(remindersView);
        root.addView(remCard);

        root.addView(section("Nhật ký nhắc gần đây"));
        LinearLayout logCard = card();
        logView = text("", 14, INK_SOFT, false);
        logView.setPadding(dp(16), dp(12), dp(16), dp(12));
        logCard.addView(logView);
        root.addView(logCard);

        root.addView(section("Quyền cần cấp một lần"));
        LinearLayout permCard = card();
        permCard.addView(optionRow("Quyền micro", "Để Ly Ly nghe gọi tên", hasMic(),
                v -> requestMic()));
        permCard.addView(optionRow("Không tối ưu pin", "Để máy không giết dịch vụ nghe",
                isBatteryFree(), v -> requestBattery()));
        permCard.addView(optionRow("Báo thức chính xác", "Để nhắc đúng giờ",
                Alarms.canExact(this), v -> requestExactAlarm()));
        root.addView(permCard);

        root.addView(section("Cấu hình máy chủ"));
        LinearLayout cfgCard = card();
        cfgCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        urlInput = input("Địa chỉ Vercel");
        urlInput.setText(ServerAddress.resolve(prefs.getString("vercel_url", "")));
        cfgCard.addView(urlInput);
        secretInput = input("Mật khẩu ghép nối");
        secretInput.setText(prefs.getString("device_secret", ""));
        cfgCard.addView(secretInput, fullLp(0, dp(12), 0, 0));
        Button saveBtn = primaryBtn("Lưu cấu hình");
        saveBtn.setOnClickListener(v -> {
            prefs.edit()
                    .putString("vercel_url", urlInput.getText().toString().trim())
                    .putString("device_secret", secretInput.getText().toString().trim())
                    .apply();
            toast("Đã lưu. Anh gọi “Ly Ly ơi” thử nhé");
        });
        cfgCard.addView(saveBtn, fullLp(0, dp(12), 0, 0));
        root.addView(cfgCard);

        setContentView(scroll);
        Alarms.rescheduleAll(this);
        refresh();

        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { refresh(); }
        };
        IntentFilter f = new IntentFilter(VoiceService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onDestroy() {
        if (receiver != null) {
            try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        }
        super.onDestroy();
    }

    private void refresh() {
        if (statusView == null) return;
        statusView.setText(VoiceService.lastStatus);
        transcriptView.setText(VoiceService.lastTranscript);
        List<Db.Reminder> list = Db.get(this).listReminders(true);
        if (list.isEmpty()) {
            remindersView.setText("Chưa có lịch nhắc nào.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (Db.Reminder r : list) {
                sb.append(Db.fmtTime(r.triggerAt)).append("  ").append(r.title)
                        .append(r.repeatDaily ? " (mỗi ngày)" : "").append("\n");
            }
            remindersView.setText(sb.toString().trim());
        }
        logView.setText(Db.get(this).logText(10));
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isBatteryFree() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestMic() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS
            }, 1);
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    private void requestBattery() {
        if (isBatteryFree()) {
            toast("Đã tắt tối ưu pin cho app rồi ạ");
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void requestExactAlarm() {
        if (Alarms.canExact(this)) {
            toast("Đã cho phép báo thức chính xác rồi ạ");
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            toast("Anh vào Cài đặt > Ứng dụng > Ly Ly Voice > Báo thức và nhắc nhở");
        }
    }

    private void startServiceAction(String action) {
        Intent i = new Intent(this, VoiceService.class);
        i.setAction(action);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private GradientDrawable shape(String fill, String stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(fill));
        g.setCornerRadius(dp(radiusDp));
        if (stroke != null) g.setStroke(dp(1), Color.parseColor(stroke));
        return g;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(shape(CARD, CARD_LINE, 28));
        c.setPadding(dp(8), dp(8), dp(8), dp(8));
        return c;
    }

    private TextView text(String s, int sp, String color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor(color));
        t.setLineSpacing(0, 1.45f);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView section(String s) {
        TextView t = text(s, 20, INK, true);
        t.setPadding(dp(4), dp(32), dp(4), dp(4));
        return t;
    }

    private TextView note(String s) {
        TextView t = text(s, 14, INK_SOFT, false);
        t.setPadding(dp(4), 0, dp(4), dp(12));
        return t;
    }

    private Button baseBtn(String s, String fill, String stroke, String ink) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(ink));
        b.setBackground(shape(fill, stroke, 20));
        b.setMinHeight(dp(52));
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        return b;
    }

    private Button primaryBtn(String s) {
        return baseBtn(s, ROSE_DEEP, null, "#FFFFFF");
    }

    private Button quietBtn(String s) {
        return baseBtn(s, CHIP, CHIP_LINE, INK);
    }

    private View voiceChip(int num, String name, String desc, boolean selected) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.VERTICAL);
        chip.setBackground(shape(selected ? "#4A2438" : CHIP,
                selected ? ROSE : CHIP_LINE, 20));
        chip.setPadding(dp(16), dp(12), dp(16), dp(12));
        chip.setMinimumHeight(dp(64));
        chip.addView(text(num + ". " + name + (selected ? "  ✓" : ""),
                16, selected ? "#FFD9E6" : INK, true));
        chip.addView(text(desc, 14, INK_SOFT, false));
        chip.setOnClickListener(v -> {
            prefs.edit().putString("voice_name", name).apply();
            toast("Đã chọn giọng " + name + ". Anh gọi Ly Ly thử nhé");
            recreate();
        });
        return chip;
    }

    private View optionRow(String title, String desc, boolean active,
                           View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (active) row.setBackground(shape("#33202E", null, 20));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setMinimumHeight(dp(56));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 16, INK, false));
        texts.addView(text(desc, 14, INK_SOFT, false));
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView mark = text(active ? "✓" : "›", 20, active ? ROSE : INK_SOFT, true);
        mark.setPadding(dp(12), 0, dp(4), 0);
        row.addView(mark);
        row.setOnClickListener(click);
        return row;
    }

    private EditText input(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(Color.parseColor(INK));
        e.setHintTextColor(Color.parseColor(INK_SOFT));
        e.setTextSize(16);
        e.setBackground(shape(CHIP, CHIP_LINE, 16));
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        e.setMinHeight(dp(52));
        return e;
    }

    private LinearLayout.LayoutParams fullLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams weightLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
