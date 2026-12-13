package com.beibei.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Khuôn mặt Ly Ly mẫu số 2 anh đã chọn: chibi tóc bob hồng pastel, má hồng, mắt long lanh.
 * Vẽ bằng vector ngay trong app để đổi biểu cảm theo trạng thái và miệng cử động
 * theo biên độ tiếng nói phát ra (VoiceService.mouthLevel), không cần file animation.
 */
public class FaceView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float smoothMouth = 0f;
    private long startTime = System.currentTimeMillis();

    public FaceView(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float w = getWidth(), h = getHeight();
        float cx = w / 2f;
        float scale = Math.min(w, h) / 100f;
        float cy = h / 2f;
        long now = System.currentTimeMillis();
        float t = (now - startTime) / 1000f;

        VoiceService.State st = VoiceService.state;
        boolean speaking = VoiceService.mouthLevel > 0.04f;
        // Miệng: theo biên độ tiếng Gemini; khi đọc nhắc bằng giọng máy thì dao động mô phỏng.
        float target = VoiceService.mouthLevel;
        if (VoiceService.ttsSpeakingPublic) {
            target = 0.35f + 0.30f * (float) Math.abs(Math.sin(t * 9.0))
                    * (0.6f + 0.4f * (float) Math.sin(t * 2.3));
        }
        smoothMouth += (target - smoothMouth) * 0.45f;
        float mouth = Math.max(0f, Math.min(1f, smoothMouth));

        // Nhịp thở / đung đưa nhẹ, nhắc lịch thì nảy vui hơn.
        float bob = (float) Math.sin(t * 1.6) * 0.8f * scale;
        if (st == VoiceService.State.REMINDING) bob = (float) Math.abs(Math.sin(t * 3.2)) * -1.6f * scale;
        cy += bob;

        // Chớp mắt mỗi ~3,4 giây.
        float blinkPhase = (t % 3.4f);
        float eyeOpen = blinkPhase < 0.12f ? 0.08f : 1f;
        if (st == VoiceService.State.CONNECTING) eyeOpen = 0.75f; // đang nghĩ, mắt hơi nheo

        // ----- Tóc bob hồng (lớp sau) -----
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.parseColor("#F6B8D0"));
        RectF hair = new RectF(cx - 34 * scale, cy - 36 * scale, cx + 34 * scale, cy + 34 * scale);
        cv.drawRoundRect(hair, 30 * scale, 30 * scale, p);
        // Viền sáng nhẹ quanh tóc
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.7f * scale);
        p.setColor(Color.parseColor("#FDE7F1"));
        cv.drawRoundRect(hair, 30 * scale, 30 * scale, p);
        p.setStyle(Paint.Style.FILL);

        // ----- Mặt -----
        p.setColor(Color.parseColor("#FFF1E6"));
        cv.drawOval(new RectF(cx - 23 * scale, cy - 24 * scale, cx + 23 * scale, cy + 26 * scale), p);

        // ----- Mái tóc -----
        p.setColor(Color.parseColor("#F8C3DA"));
        Path fringe = new Path();
        fringe.moveTo(cx - 24 * scale, cy - 8 * scale);
        fringe.cubicTo(cx - 24 * scale, cy - 30 * scale, cx - 10 * scale, cy - 36 * scale,
                cx, cy - 35 * scale);
        fringe.cubicTo(cx + 12 * scale, cy - 36 * scale, cx + 24 * scale, cy - 30 * scale,
                cx + 24 * scale, cy - 8 * scale);
        // Lượn sóng mái
        fringe.cubicTo(cx + 18 * scale, cy - 14 * scale, cx + 14 * scale, cy - 10 * scale,
                cx + 10 * scale, cy - 15 * scale);
        fringe.cubicTo(cx + 6 * scale, cy - 19 * scale, cx + 3 * scale, cy - 13 * scale,
                cx, cy - 16 * scale);
        fringe.cubicTo(cx - 4 * scale, cy - 19 * scale, cx - 7 * scale, cy - 13 * scale,
                cx - 11 * scale, cy - 15 * scale);
        fringe.cubicTo(cx - 15 * scale, cy - 10 * scale, cx - 19 * scale, cy - 14 * scale,
                cx - 24 * scale, cy - 8 * scale);
        fringe.close();
        cv.drawPath(fringe, p);
        // Tóc mai hai bên
        p.setColor(Color.parseColor("#F6B8D0"));
        cv.drawRoundRect(new RectF(cx - 30 * scale, cy - 18 * scale, cx - 20 * scale, cy + 26 * scale),
                5 * scale, 5 * scale, p);
        cv.drawRoundRect(new RectF(cx + 20 * scale, cy - 18 * scale, cx + 30 * scale, cy + 26 * scale),
                5 * scale, 5 * scale, p);

        // ----- Má hồng -----
        p.setColor(Color.argb(120, 248, 150, 180));
        cv.drawOval(new RectF(cx - 19 * scale, cy + 6 * scale, cx - 10 * scale, cy + 12 * scale), p);
        cv.drawOval(new RectF(cx + 10 * scale, cy + 6 * scale, cx + 19 * scale, cy + 12 * scale), p);

        // ----- Mắt -----
        float eyeY = cy + 1 * scale;
        float eyeDx = 10.5f * scale;
        float lookX = 0, lookY = 0;
        if (st == VoiceService.State.CONNECTING) { lookY = -1.2f * scale; lookX = (float) Math.sin(t * 1.4) * 1.4f * scale; }
        if (st == VoiceService.State.WAKE || st == VoiceService.State.STOPPED) lookY = 0.4f * scale;
        drawEye(cv, cx - eyeDx + lookX, eyeY + lookY, scale, eyeOpen, st);
        drawEye(cv, cx + eyeDx + lookX, eyeY + lookY, scale, eyeOpen, st);

        // Lông mày: nhắc lịch/vui thì cong lên, đang nghĩ thì hơi nhíu.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(0.9f * scale);
        p.setColor(Color.parseColor("#B06A8C"));
        float browLift = (st == VoiceService.State.REMINDING || speaking) ? -1.2f * scale : 0;
        if (st == VoiceService.State.CONNECTING) browLift = 0.8f * scale;
        cv.drawArc(new RectF(cx - eyeDx - 4.5f * scale, eyeY - 9 * scale + browLift,
                cx - eyeDx + 4.5f * scale, eyeY - 3 * scale + browLift), 200, 140, false, p);
        cv.drawArc(new RectF(cx + eyeDx - 4.5f * scale, eyeY - 9 * scale + browLift,
                cx + eyeDx + 4.5f * scale, eyeY - 3 * scale + browLift), 200, 140, false, p);
        p.setStyle(Paint.Style.FILL);

        // ----- Mũi nhỏ -----
        p.setColor(Color.parseColor("#E8A0B4"));
        cv.drawOval(new RectF(cx - 0.7f * scale, cy + 7.5f * scale, cx + 0.7f * scale, cy + 9 * scale), p);

        // ----- Miệng cử động theo tiếng -----
        float mouthY = cy + 14.5f * scale;
        if (mouth > 0.05f) {
            float mw = (3.2f + mouth * 2.4f) * scale;
            float mh = (0.8f + mouth * 5.2f) * scale;
            p.setColor(Color.parseColor("#A63D5E"));
            cv.drawOval(new RectF(cx - mw, mouthY - mh / 2, cx + mw, mouthY + mh / 2), p);
            // Lưỡi
            p.setColor(Color.parseColor("#F28BA8"));
            cv.drawOval(new RectF(cx - mw * 0.62f, mouthY + mh * 0.08f,
                    cx + mw * 0.62f, mouthY + mh * 0.48f), p);
        } else {
            // Cười mỉm; nhắc lịch cười tươi hơn.
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(1.1f * scale);
            p.setColor(Color.parseColor("#C4507A"));
            float smile = st == VoiceService.State.REMINDING ? 5.5f : 4.2f;
            cv.drawArc(new RectF(cx - smile * scale, mouthY - 3.4f * scale,
                    cx + smile * scale, mouthY + 2.6f * scale), 25, 130, false, p);
            p.setStyle(Paint.Style.FILL);
        }

        // ----- Dấu hiệu trạng thái -----
        if (st == VoiceService.State.CONNECTING) {
            // Ba chấm đang nghĩ
            for (int i = 0; i < 3; i++) {
                float a = 0.35f + 0.65f * (float) Math.abs(Math.sin(t * 2.6 - i * 0.7));
                p.setColor(Color.argb((int) (a * 255), 125, 211, 252));
                cv.drawCircle(cx + (i - 1) * 6 * scale, cy - 44 * scale, 1.7f * scale, p);
            }
        } else if (st == VoiceService.State.SESSION && !speaking) {
            // Vòng sóng đang nghe quanh mặt
            float r = (40 + 3 * (float) Math.sin(t * 3.0)) * scale;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(0.8f * scale);
            p.setColor(Color.argb(110, 125, 211, 252));
            cv.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.FILL);
        } else if (st == VoiceService.State.REMINDING) {
            // Chuông nhắc nhỏ phía trên
            p.setColor(Color.parseColor("#FCD34D"));
            float bx = cx + 30 * scale, by = cy - 38 * scale + (float) Math.sin(t * 6) * 1.2f * scale;
            cv.drawCircle(bx, by, 4.6f * scale, p);
            p.setColor(Color.parseColor("#B45309"));
            cv.drawCircle(bx, by + 4.8f * scale, 1.5f * scale, p);
        }

        // Vẽ lại liên tục khi đang hiện (màn hình tắt thì view không vẽ, không tốn pin).
        postInvalidateDelayed(33);
    }

    private void drawEye(Canvas cv, float ex, float ey, float scale, float open,
                         VoiceService.State st) {
        float ew = 4.6f * scale;
        float eh = 6.2f * scale * Math.max(0.06f, open);
        // Tròng mắt tím long lanh
        p.setColor(Color.parseColor("#7C3AED"));
        cv.drawOval(new RectF(ex - ew, ey - eh, ex + ew, ey + eh), p);
        p.setColor(Color.parseColor("#4C1D95"));
        cv.drawOval(new RectF(ex - ew * 0.55f, ey - eh * 0.62f, ex + ew * 0.55f, ey + eh * 0.62f), p);
        if (open > 0.3f) {
            // Điểm sáng
            p.setColor(Color.WHITE);
            cv.drawCircle(ex - ew * 0.32f, ey - eh * 0.38f, 1.35f * scale, p);
            cv.drawCircle(ex + ew * 0.34f, ey + eh * 0.30f, 0.8f * scale, p);
            // Lông mi trên
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(1.15f * scale);
            p.setColor(Color.parseColor("#5B2A44"));
            cv.drawArc(new RectF(ex - ew - 0.6f * scale, ey - eh - 1.2f * scale,
                    ex + ew + 0.6f * scale, ey + eh * 0.4f), 190, 160, false, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
}
