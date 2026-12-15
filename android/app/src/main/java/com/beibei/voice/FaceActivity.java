package com.beibei.voice;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Màn hình khuôn mặt Ly Ly: tự sáng lên khi được gọi tên hoặc đến giờ nhắc,
 * hiện biểu cảm theo trạng thái, xong việc tự đóng để màn hình tối lại (tránh lưu ảnh AMOLED).
 * Chạm hai lần, hoặc nút nhỏ góc dưới, để mở trang cài đặt. Một chạm nhầm không đóng mặt.
 */
public class FaceActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView caption;
    private long idleSince = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String text = captionForState();
            if (!text.contentEquals(caption.getText())) caption.setText(text);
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
            handler.postDelayed(this, 500);
        }
    };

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
        lp.screenBrightness = 0.45f;
        getWindow().setAttributes(lp);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        FaceView face = new FaceView(this);
        root.addView(face, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        caption = new TextView(this);
        caption.setTextColor(Color.parseColor("#F9C6DA"));
        caption.setTextSize(19);
        caption.setGravity(Gravity.CENTER);
        float d = getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM;
        clp.bottomMargin = Math.round(84f * d);
        root.addView(caption, clp);

        TextView hint = new TextView(this);
        hint.setText("Chạm hai lần để mở cài đặt");
        hint.setTextColor(Color.parseColor("#F9C6DA"));
        hint.setAlpha(0.72f);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.BOTTOM;
        hlp.bottomMargin = Math.round(40f * d);
        root.addView(hint, hlp);

        GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(MotionEvent e) {
                openSettings();
                return true;
            }
        });
        root.setOnTouchListener((v, e) -> {
            taps.onTouchEvent(e);
            return true;
        });
        hint.setOnClickListener(v -> openSettings());
        setContentView(root);
        hideSystemUi();
    }

    private void openSettings() {
        startActivity(new android.content.Intent(this, MainActivity.class));
        finish();
    }

    private String captionForState() {
        switch (VoiceService.state) {
            case CONNECTING: return "Đang kết nối…";
            case SESSION:
                if (VoiceService.mouthLevel > 0.04f) return "Ly Ly đang nói";
                return VoiceService.sessionInputOpen ? "Em đang nghe" : "Gọi “Ly Ly” để nói tiếp";
            case REMINDING: return "Đến giờ nhắc";
            case LOADING: return "Đang chuẩn bị micro…";
            case STOPPING: return "Đang dừng nghe…";
            case STOPPED: return "Đã dừng nghe";
            default: return "Đang chờ gọi “Ly Ly”";
        }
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
