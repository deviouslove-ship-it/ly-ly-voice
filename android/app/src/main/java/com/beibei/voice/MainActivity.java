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
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;

import com.beibei.voice.VoiceControls.State;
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
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
    private Button startBtn, stopBtn, talkBtn, ackBtn, snoozeBtn;
    private LinearLayout reminderActions;
    private TextView micInfoView;
    private View micPermission, batteryPermission, alarmPermission;
    private final Map<String, View> micRows = new HashMap<>();
    private final Map<String, View> voiceChips = new HashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService reminderWorker = Executors.newSingleThreadExecutor();
    private boolean refreshPosted;
    private State renderedState;
    private final Runnable refreshUi = () -> {
        refreshPosted = false;
        refresh();
    };
    private boolean reminderReadInFlight;
    private boolean hadExactAlarmPermission;
    private long reminderReadAt = -5000L;
    private String awaitingPermission;
    private String pendingAction;
    private State pendingFrom;
    private String pendingStatus;
    private final SharedPreferences.OnSharedPreferenceChangeListener onPrefsChanged =
            (prefs, key) -> {
                if ("mic_pref".equals(key) || "voice_name".equals(key)) refreshChoices();
            };
    private final Runnable recoverControls = () -> {
        if (pendingAction == null || isDestroyed()) return;
        pendingAction = null;
        refresh();
        toast("Chưa nhận được trạng thái mới. Anh thử lại nhé.");
    };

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
        startBtn = primaryBtn("Bật nghe gọi tên");
        startBtn.setOnClickListener(v -> {
            if (!hasMic()) { awaitingPermission = VoiceService.ACTION_START_LISTEN; requestMic(); return; }
            startServiceAction(VoiceService.ACTION_START_LISTEN);
        });
        stopBtn = quietBtn("Dừng nghe");
        stopBtn.setOnClickListener(v -> startServiceAction(VoiceService.ACTION_STOP));
        actions.addView(startBtn, weightLp(0, 0, dp(6), 0));
        actions.addView(stopBtn, weightLp(dp(6), 0, 0, 0));
        root.addView(actions);
        talkBtn = quietBtn("Nói chuyện ngay");
        talkBtn.setOnClickListener(v -> {
            State state = VoiceService.state;
            if (VoiceControls.canEndTalk(state)) {
                startServiceAction(VoiceService.ACTION_END_TALK);
            } else if (VoiceControls.canTalk(state)) {
                if (!hasMic()) { awaitingPermission = VoiceService.ACTION_TALK; requestMic(); return; }
                if (prefs.getString("device_secret", "").trim().isEmpty()) {
                    toast("Nhập mật khẩu ghép nối rồi bấm Lưu cấu hình trước nhé.");
                    secretInput.requestFocus();
                    return;
                }
                startServiceAction(VoiceService.ACTION_TALK);
            }
        });
        root.addView(talkBtn, fullLp(0, dp(12), 0, 0));
        reminderActions = new LinearLayout(this);
        reminderActions.setOrientation(LinearLayout.HORIZONTAL);
        ackBtn = primaryBtn("Biết rồi");
        snoozeBtn = quietBtn("Hoãn 5 phút");
        ackBtn.setOnClickListener(v -> startServiceAction(VoiceService.ACTION_ACK));
        snoozeBtn.setOnClickListener(v -> startServiceAction(VoiceService.ACTION_SNOOZE));
        reminderActions.addView(ackBtn, weightLp(0, 0, dp(6), 0));
        reminderActions.addView(snoozeBtn, weightLp(dp(6), 0, 0, 0));
        root.addView(reminderActions, fullLp(0, dp(12), 0, 0));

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
            View first = voiceChip(i + 1, voiceNames[i], voiceDesc[i], voiceNames[i].equals(currentVoice));
            View second = voiceChip(i + 2, voiceNames[i + 1], voiceDesc[i + 1], voiceNames[i + 1].equals(currentVoice));
            voiceChips.put(voiceNames[i], first);
            voiceChips.put(voiceNames[i + 1], second);
            row.addView(first, weightLp(0, dp(6), dp(6), 0));
            row.addView(second, weightLp(dp(6), dp(6), 0, 0));
            root.addView(row);
        }

        root.addView(section("Micro thu tiếng"));
        micInfoView = note(VoiceService.micInfo);
        root.addView(micInfoView);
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
            View row = optionRow(opt[1], opt[2], opt[0].equals(currentMic), v -> {
                prefs.edit().putString("mic_pref", opt[0]).apply();
                refreshChoices();
                State st = VoiceService.state;
                if (st == State.WAKE || st == State.LOADING || st == State.CONNECTING
                        || st == State.SESSION || st == State.REMINDING) {
                    sendServiceAction(VoiceService.ACTION_UPDATE_MIC);
                    toast(st == State.WAKE ? "Đang đổi micro…" : "Đã chọn. Dùng khi Ly Ly quay lại chờ gọi tên.");
                } else {
                    toast("Đã chọn. Dùng khi anh bật nghe lần tới.");
                }
            });
            micRows.put(opt[0], row);
            micCard.addView(row);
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
        micPermission = optionRow("Quyền micro", "Để Ly Ly nghe gọi tên", hasMic(),
                v -> { if (hasMic()) toast("Đã có quyền micro."); else requestMic(); });
        batteryPermission = optionRow("Không tối ưu pin", "Để máy không tắt chế độ nghe nền",
                isBatteryFree(), v -> requestBattery());
        alarmPermission = optionRow("Báo thức chính xác", "Để nhắc đúng giờ",
                Alarms.canExact(this), v -> requestExactAlarm());
        permCard.addView(micPermission);
        permCard.addView(batteryPermission);
        permCard.addView(alarmPermission);
        root.addView(permCard);

        root.addView(section("Cấu hình máy chủ"));
        LinearLayout cfgCard = card();
        cfgCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        urlInput = input("Địa chỉ Vercel");
        urlInput.setText(ServerAddress.resolve(prefs.getString("vercel_url", "")));
        cfgCard.addView(urlInput);
        secretInput = input("Mật khẩu ghép nối");
        secretInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secretInput.setText(prefs.getString("device_secret", ""));
        cfgCard.addView(secretInput, fullLp(0, dp(12), 0, 0));
        Button saveBtn = primaryBtn("Lưu cấu hình");
        saveBtn.setOnClickListener(v -> {
            String url = ServerAddress.resolve(urlInput.getText().toString());
            if (!ServerAddress.isValidHttpsBase(url)) {
                urlInput.setError("Nhập địa chỉ HTTPS hợp lệ, không kèm tham số hay tài khoản.");
                return;
            }
            String secret = secretInput.getText().toString().trim();
            if (secret.isEmpty()) {
                secretInput.setError("Thiếu mật khẩu ghép nối.");
                return;
            }
            prefs.edit().putString("vercel_url", url).putString("device_secret", secret).apply();
            urlInput.setText(url);
            toast("Đã lưu. Dùng từ lần kết nối tiếp theo.");
        });
        cfgCard.addView(saveBtn, fullLp(0, dp(12), 0, 0));
        root.addView(cfgCard);

        setContentView(scroll);
        prefs.registerOnSharedPreferenceChangeListener(onPrefsChanged);
        hadExactAlarmPermission = Alarms.canExact(this);
        rescheduleLocalReminders();
        refresh();

        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (VoiceService.ACTION_REMINDERS_CHANGED.equals(i.getAction())) reminderReadAt = -5000L;
                if (VoiceService.state != renderedState || VoiceService.ACTION_REMINDERS_CHANGED.equals(i.getAction())) {
                    // Refresh immediately for actual state changes; throttle streaming text.
                    refresh();
                } else if (!refreshPosted) {
                    refreshPosted = true;
                    ui.postDelayed(refreshUi, 120L);
                }
            }
        };
        IntentFilter f = new IntentFilter(VoiceService.ACTION_STATUS);
        f.addAction(VoiceService.ACTION_REMINDERS_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);
    }

    @Override protected void onResume() {
        super.onResume();
        reminderReadAt = -5000L;
        boolean canExact = Alarms.canExact(this);
        if (canExact && !hadExactAlarmPermission) rescheduleLocalReminders();
        hadExactAlarmPermission = canExact;
        refreshChoices();
        refresh();
    }

    @Override protected void onDestroy() {
        if (receiver != null) {
            try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        }
        prefs.unregisterOnSharedPreferenceChangeListener(onPrefsChanged);
        ui.removeCallbacksAndMessages(null);
        reminderWorker.shutdownNow();
        super.onDestroy();
    }

    private void refresh() {
        if (statusView == null) return;
        State st = VoiceService.state;
        renderedState = st;
        if (pendingAction != null && (st != pendingFrom || !VoiceService.lastStatus.equals(pendingStatus))) {
            pendingAction = null;
            ui.removeCallbacks(recoverControls);
        }
        String status = pendingAction == null ? VoiceService.lastStatus : "Đang xử lý thao tác…";
        if (!status.contentEquals(statusView.getText())) statusView.setText(status);
        String transcript = VoiceService.lastTranscript;
        if (!transcript.contentEquals(transcriptView.getText())) transcriptView.setText(transcript);
        if (!VoiceService.micInfo.contentEquals(micInfoView.getText())) micInfoView.setText(VoiceService.micInfo);
        // Always allow the user to cancel a newly started or connecting request as soon as its state arrives.
        boolean ready = pendingAction == null;
        enable(startBtn, ready && VoiceControls.canStart(st));
        enable(stopBtn, ready && VoiceControls.canStop(st));
        enable(talkBtn, ready && (VoiceControls.canTalk(st) || VoiceControls.canEndTalk(st)));
        String talkLabel = VoiceControls.talkLabel(st);
        if (!talkLabel.contentEquals(talkBtn.getText())) talkBtn.setText(talkLabel);
        boolean canConfirm = st == State.REMINDING && VoiceService.reminderActionsReady;
        reminderActions.setVisibility(canConfirm ? View.VISIBLE : View.GONE);
        enable(ackBtn, ready && canConfirm);
        enable(snoozeBtn, ready && canConfirm);
        readReminderSummary();
    }

    private static void enable(Button button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.48f);
    }

    private void readReminderSummary() {
        long now = SystemClock.elapsedRealtime();
        if (reminderReadInFlight || now - reminderReadAt < 5_000L || reminderWorker.isShutdown()) return;
        reminderReadAt = now;
        reminderReadInFlight = true;
        Context app = getApplicationContext();
        reminderWorker.execute(() -> {
            String reminders;
            String log;
            try {
                List<Db.Reminder> list = Db.get(app).listReminders(true);
                StringBuilder sb = new StringBuilder();
                for (Db.Reminder r : list) {
                    sb.append(Db.fmtTime(r.triggerAt)).append("  ").append(r.title)
                            .append(r.repeatDaily ? " (mỗi ngày)" : "").append("\n");
                }
                reminders = list.isEmpty() ? "Chưa có lịch nhắc nào." : sb.toString().trim();
                log = Db.get(app).logText(10);
            } catch (RuntimeException e) {
                Log.w("LyLyVoice", "Đọc lịch nhắc lỗi", e);
                reminders = "Chưa đọc được lịch nhắc.";
                log = "Chưa đọc được nhật ký.";
            }
            String remindersText = reminders, logText = log;
            ui.post(() -> {
                if (isDestroyed()) return;
                reminderReadInFlight = false;
                remindersView.setText(remindersText);
                logView.setText(logText);
                if (reminderReadAt < 0) readReminderSummary();
            });
        });
    }

    private void refreshChoices() {
        String voice = prefs.getString("voice_name", "Callirrhoe");
        for (Map.Entry<String, View> entry : voiceChips.entrySet()) {
            setVoiceSelected(entry.getValue(), entry.getKey().equals(voice));
        }
        String mic = prefs.getString("mic_pref", "auto");
        for (Map.Entry<String, View> entry : micRows.entrySet()) {
            setRowActive(entry.getValue(), entry.getKey().equals(mic));
        }
        setRowActive(micPermission, hasMic());
        setRowActive(batteryPermission, isBatteryFree());
        setRowActive(alarmPermission, Alarms.canExact(this));
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                                      int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != 1) return;
        String action = awaitingPermission;
        awaitingPermission = null;
        refreshChoices();
        if (action == null) return;
        if (!hasMic()) {
            toast("Chưa có quyền micro nên Ly Ly chưa bật nghe.");
        } else if (VoiceService.ACTION_TALK.equals(action)
                && prefs.getString("device_secret", "").trim().isEmpty()) {
            toast("Nhập mật khẩu ghép nối rồi bấm Lưu cấu hình trước nhé.");
            secretInput.requestFocus();
        } else {
            startServiceAction(action);
        }
    }

    private void rescheduleLocalReminders() {
        Context app = getApplicationContext();
        reminderWorker.execute(() -> {
            try { Alarms.rescheduleAll(app); }
            catch (RuntimeException e) { Log.w("LyLyVoice", "Không lên lịch được", e); }
        });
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
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (RuntimeException ignored) { toast("Anh mở Cài đặt > Pin để chỉnh cho Ly Ly Voice."); }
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
        if (pendingAction != null) return;
        pendingFrom = VoiceService.state;
        pendingStatus = VoiceService.lastStatus;
        if (sendServiceAction(action)) {
            pendingAction = action;
            refresh();
            ui.postDelayed(recoverControls, 5_000L);
        }
    }

    private boolean sendServiceAction(String action) {
        Intent i = new Intent(this, VoiceService.class).setAction(action);
        try {
            if (VoiceService.ACTION_START_LISTEN.equals(action) || VoiceService.ACTION_TALK.equals(action)) {
                startForegroundService(i);
            } else {
                // Stop, end and settings changes are commands to an existing service,
                // not requests to start a new foreground microphone service.
                if (VoiceService.state == State.STOPPED || VoiceService.state == State.STOPPING) return false;
                startService(i);
            }
            return true;
        } catch (RuntimeException e) {
            Log.w("LyLyVoice", "Không gửi được thao tác " + action, e);
            toast("Không thực hiện được thao tác. Anh mở lại app rồi thử nhé.");
            return false;
        }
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
        String label = num + ". " + name;
        chip.setTag(label);
        chip.addView(text(label + (selected ? "  ✓" : ""),
                16, selected ? "#FFD9E6" : INK, true));
        chip.addView(text(desc, 14, INK_SOFT, false));
        chip.setOnClickListener(v -> {
            prefs.edit().putString("voice_name", name).apply();
            refreshChoices();
            toast("Đã chọn giọng " + name + ". Dùng từ lần kết nối tiếp theo.");
        });
        setVoiceSelected(chip, selected);
        return chip;
    }

    private View optionRow(String title, String desc, boolean active,
                           View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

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
        setRowActive(row, active);
        return row;
    }

    private void setRowActive(View view, boolean active) {
        if (view == null) return;
        LinearLayout row = (LinearLayout) view;
        TextView mark = (TextView) row.getChildAt(1);
        mark.setText(active ? "✓" : "›");
        mark.setTextColor(Color.parseColor(active ? ROSE : INK_SOFT));
        row.setSelected(active);
        row.setBackground(active ? shape("#33202E", null, 20) : null);
    }

    private void setVoiceSelected(View view, boolean selected) {
        LinearLayout chip = (LinearLayout) view;
        TextView name = (TextView) chip.getChildAt(0);
        name.setText(chip.getTag() + (selected ? " ✓" : ""));
        name.setTextColor(Color.parseColor(selected ? "#FFD9E6" : INK));
        chip.setSelected(selected);
        chip.setBackground(shape(selected ? "#4A2438" : CHIP, selected ? ROSE : CHIP_LINE, 20));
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
