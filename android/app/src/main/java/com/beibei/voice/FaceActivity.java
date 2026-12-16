package com.beibei.voice;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Màn hình khuôn mặt Ly Ly toàn màn hình (nền đen thuần bảo vệ AMOLED):
 * - Huy hiệu trạng thái phát sáng phía trên, chân dung biểu cảm giữa màn hình,
 *   phụ đề hội thoại trực tiếp và nút thao tác nhanh (Biết rồi / Hoãn 5 phút khi nhắc lịch,
 *   hoặc Kết thúc khi đang trò chuyện).
 * - Chạm hai lần hoặc nút Cài đặt để mở MainActivity; tự đóng sau 6 giây hết phiên.
 */
public class FaceActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView badgeDot, badgeText, caption, transcript;
    private LinearLayout badgePill, reminderBar, sessionBar;
    private long idleSince = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateVisualState();
            VoiceControls.State st = VoiceService.state;
            boolean active = st == VoiceControls.State.CONNECTING
                    || st == VoiceControls.State.SESSION
                    || st == VoiceControls.State.REMINDING;
            if (active) {
                idleSince = 0;
            } else {
                if (idleSince == 0) idleSince = System.currentTimeMillis();
                // Xong việc 6 giây thì đóng, trả màn hình về tối.
                if (System.currentTimeMillis() - idleSince > 6000) {
                    finish();
                    return;
                }
            }
            handler.postDelayed(this, 200);
        }
    };

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 0.48f;
        getWindow().setAttributes(lp);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        FaceView face = new FaceView(this);
        root.addView(face, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Huy hiệu trạng thái nổi phía trên
        badgePill = new LinearLayout(this);
        badgePill.setOrientation(LinearLayout.HORIZONTAL);
        badgePill.setGravity(Gravity.CENTER_VERTICAL);
        badgePill.setPadding(dp(14), dp(7), dp(16), dp(7));
        badgePill.setBackground(pill("#1C1324", "#3E2C4A", 24));
        badgeDot = new TextView(this);
        badgeDot.setText("●");
        badgeDot.setTextSize(11);
        badgeDot.setPadding(0, 0, dp(8), 0);
        badgeText = new TextView(this);
        badgeText.setTextColor(Color.parseColor("#FAF2F7"));
        badgeText.setTextSize(13);
        badgeText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badgePill.addView(badgeDot);
        badgePill.addView(badgeText);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        blp.topMargin = dp(42);
        root.addView(badgePill, blp);

        // Khối đáy: tiêu đề trạng thái + phụ đề hội thoại + nút thao tác nhanh
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(22), 0, dp(22), dp(28));

        caption = new TextView(this);
        caption.setTextColor(Color.parseColor("#FAD4E4"));
        caption.setTextSize(20);
        caption.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        caption.setGravity(Gravity.CENTER);
        bottom.addView(caption);

        transcript = new TextView(this);
        transcript.setTextColor(Color.parseColor("#C9B7C7"));
        transcript.setTextSize(14);
        transcript.setGravity(Gravity.CENTER);
        transcript.setMaxLines(2);
        transcript.setEllipsize(TextUtils.TruncateAt.END);
        transcript.setPadding(dp(14), dp(8), dp(14), dp(8));
        transcript.setBackground(pill("#18101F", "#33233D", 16));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        bottom.addView(transcript, tlp);

        // Nút xác nhận trực tiếp khi nhắc lịch reo
        reminderBar = new LinearLayout(this);
        reminderBar.setOrientation(LinearLayout.HORIZONTAL);
        reminderBar.setGravity(Gravity.CENTER);
        Button ack = quickBtn("Biết rồi", "#D94F82", null, "#FFFFFF");
        Button snooze = quickBtn("Hoãn 5 phút", "#2A1E33", "#4F3A5E", "#FAF2F7");
        ack.setOnClickListener(v -> sendCommand(VoiceService.ACTION_ACK));
        snooze.setOnClickListener(v -> sendCommand(VoiceService.ACTION_SNOOZE));
        LinearLayout.LayoutParams rBtn1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rBtn1.rightMargin = dp(8);
        LinearLayout.LayoutParams rBtn2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rBtn2.leftMargin = dp(8);
        reminderBar.addView(ack, rBtn1);
        reminderBar.addView(snooze, rBtn2);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        bottom.addView(reminderBar, rlp);

        // Thanh thao tác nhẹ khi đang hội thoại hoặc mở cài đặt
        sessionBar = new LinearLayout(this);
        sessionBar.setOrientation(LinearLayout.HORIZONTAL);
        sessionBar.setGravity(Gravity.CENTER);
        Button endBtn = quickBtn("Kết thúc", "#2A1A28", "#6B3855", "#FFD4E4");
        endBtn.setOnClickListener(v -> sendCommand(VoiceService.ACTION_END_TALK));
        Button settingsBtn = quickBtn("Cài đặt", "#1C1424", "#3A2A45", "#D4C2D4");
        settingsBtn.setOnClickListener(v -> openSettings());
        LinearLayout.LayoutParams sBtn1 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sBtn1.rightMargin = dp(10);
        sessionBar.addView(endBtn, sBtn1);
        sessionBar.addView(settingsBtn);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12);
        bottom.addView(sessionBar, slp);

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bottomLp.gravity = Gravity.BOTTOM;
        root.addView(bottom, bottomLp);

        GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(MotionEvent e) {
                openSettings();
                return true;
            }
        });
        root.setOnTouchListener((v, e) -> {
            taps.onTouchEvent(e);
            face.onTouchEvent(e);
            return true;
        });
        setContentView(root);
        hideSystemUi();
        updateVisualState();
    }

    private void updateVisualState() {
        VoiceControls.State st = VoiceService.state;
        String text = captionForState(st);
        if (!text.contentEquals(caption.getText())) caption.setText(text);

        int dotColor;
        String pillLabel;
        if (st == VoiceControls.State.CONNECTING || st == VoiceControls.State.LOADING) {
            dotColor = Color.parseColor("#C9B6F2");
            pillLabel = "ĐANG KẾT NỐI";
        } else if (st == VoiceControls.State.REMINDING) {
            dotColor = Color.parseColor("#F2C14E");
            pillLabel = "NHẮC LỊCH";
        } else if (st == VoiceControls.State.SESSION) {
            if (VoiceService.mouthLevel > 0.04f) {
                dotColor = Color.parseColor("#F27CA7");
                pillLabel = "LY LY ĐANG NÓI";
            } else if (VoiceService.isThinking) {
                dotColor = Color.parseColor("#C9B6F2");
                pillLabel = "ĐANG SUY NGHĨ";
            } else {
                dotColor = Color.parseColor("#7FE3C3");
                pillLabel = "ĐANG NGHE";
            }
        } else if (st == VoiceControls.State.WAKE) {
            dotColor = Color.parseColor("#F9C6DA");
            pillLabel = "SẴN SÀNG";
        } else {
            dotColor = Color.parseColor("#8C7394");
            pillLabel = "ĐANG NGHỈ";
        }
        badgeDot.setTextColor(dotColor);
        if (!pillLabel.contentEquals(badgeText.getText())) badgeText.setText(pillLabel);

        String liveText = VoiceService.lastTranscript;
        boolean showTranscript = liveText != null && !liveText.trim().isEmpty()
                && (st == VoiceControls.State.SESSION || st == VoiceControls.State.REMINDING);
        transcript.setVisibility(showTranscript ? View.VISIBLE : View.GONE);
        if (showTranscript && !liveText.contentEquals(transcript.getText())) {
            transcript.setText(liveText);
        }

        boolean showReminder = st == VoiceControls.State.REMINDING && VoiceService.reminderActionsReady;
        reminderBar.setVisibility(showReminder ? View.VISIBLE : View.GONE);
        boolean canEnd = VoiceControls.canEndTalk(st);
        sessionBar.getChildAt(0).setVisibility(canEnd ? View.VISIBLE : View.GONE);
    }

    private void sendCommand(String action) {
        try {
            startService(new Intent(this, VoiceService.class).setAction(action));
        } catch (RuntimeException ignored) { }
    }

    private void openSettings() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private String captionForState(VoiceControls.State st) {
        switch (st) {
            case CONNECTING: return "Đang kết nối với Ly Ly…";
            case SESSION:
                if (VoiceService.mouthLevel > 0.04f) return "Ly Ly đang trả lời";
                if (VoiceService.isThinking) return "Đợi em nghĩ một chút nhé…";
                return VoiceService.sessionInputOpen ? "Em đang lắng nghe" : "Gọi “Ly Ly” để nói tiếp";
            case REMINDING: return "Đến giờ nhắc rồi ạ!";
            case LOADING: return "Đang chuẩn bị micro…";
            case STOPPING: return "Đang dừng nghe…";
            case STOPPED: return "Ly Ly đang nghỉ";
            default: return "Đang chờ gọi “Ly Ly”";
        }
    }

    private GradientDrawable pill(String fillHex, String strokeHex, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(fillHex));
        g.setCornerRadius(dp(radiusDp));
        if (strokeHex != null) g.setStroke(dp(1), Color.parseColor(strokeHex));
        return g;
    }

    private Button quickBtn(String label, String fillHex, String strokeHex, String inkHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(Color.parseColor(inkHex));
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setBackground(pill(fillHex, strokeHex, 20));
        b.setMinHeight(dp(44));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        return b;
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }

    @Override protected void onResume() {
        super.onResume();
        hideSystemUi();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }
}
