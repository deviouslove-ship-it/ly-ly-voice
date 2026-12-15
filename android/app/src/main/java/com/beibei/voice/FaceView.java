package com.beibei.voice;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Chân dung Ly Ly trong một vòng tròn duy nhất.
 * Ảnh đã bỏ nền đen (alpha = 0) và được canh sao tai mèo cùng nơ nằm gọn trong
 * vòng nội tiếp. BitmapShader vẽ đúng hình tròn đó, nên không còn khối chữ nhật
 * nào — kể cả khi ảnh còn điểm tối ở đồng tử. Vầng sáng, sóng nghe, cung nối,
 * vạch nói và hào quang nhắc đều bắt đầu từ mép vòng trở ra, đồng tâm.
 * Mọi Paint, Path, Matrix tạo một lần. onDraw không cấp phát đối tượng mới.
 */
public class FaceView extends View {
    public static final int MODE_OLED = 0;
    public static final int MODE_PREVIEW = 1;

    private static final int SPARKLES = 18;
    private static final int BARS = 16;
    private static final int RINGS = 3;
    private static final int ORBITS = 7;
    /** Tầm xa nhất của hiệu ứng, tính theo bán kính avatar. */
    private static final float OUTER = 1.38f;

    private final int mode;
    private final float density;
    private final Bitmap face;
    private final BitmapShader faceShader;
    private final Matrix shaderMx = new Matrix();
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Path clip = new Path();
    private final float[] sparkAng = new float[SPARKLES];
    private final float[] sparkRad = new float[SPARKLES];
    private final float[] sparkPh = new float[SPARKLES];
    private final float[] sparkSz = new float[SPARKLES];
    private final float[] barSeed = new float[BARS];

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (!animating) return;
            if (getWindowVisibility() == VISIBLE && isShown()) {
                invalidate();
                postDelayed(this, mode == MODE_PREVIEW ? 66L : 33L);
            } else {
                postDelayed(this, 200L);
            }
        }
    };

    private boolean animating;
    private long t0;
    private float corner;
    private float bottomReserve;
    private float smooth;
    private float wIdle = 1f;
    private float wConn;
    private float wListen;
    private float wSpeak;
    private float wRemind;
    private boolean clipReady;

    public FaceView(Context c) {
        this(c, MODE_OLED);
    }

    public FaceView(Context c, int mode) {
        super(c);
        this.mode = mode;
        t0 = System.currentTimeMillis();
        density = c.getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        fill.setStyle(Paint.Style.FILL);
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inScaled = false;
        opt.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = null;
        try {
            decoded = BitmapFactory.decodeResource(c.getResources(), R.drawable.lyly_face, opt);
        } catch (Exception ignored) { }
        face = decoded;
        if (face != null) {
            faceShader = new BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            facePaint.setShader(faceShader);
        } else {
            faceShader = null;
        }
        corner = 28f * density;
        bottomReserve = mode == MODE_OLED ? 168f * density : 6f * density;
        // Thẻ cài đặt đã là #221826. Preview trong suốt để không đè thêm chữ nhật đen.
        // Màn hình mặt (OLED) giữ nền đen toàn phần.
        setBackgroundColor(mode == MODE_PREVIEW ? Color.TRANSPARENT : Color.BLACK);
        for (int i = 0; i < SPARKLES; i++) {
            sparkAng[i] = i * 0.79f;
            sparkRad[i] = 0.42f + (i % 6) * 0.07f;
            sparkPh[i] = i * 1.17f;
            sparkSz[i] = density * (1.6f + (i % 4) * 0.7f);
        }
        for (int i = 0; i < BARS; i++) barSeed[i] = 0.45f + (i % 5) * 0.11f;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        animating = true;
        removeCallbacks(frame);
        postOnAnimation(frame);
    }

    @Override protected void onDetachedFromWindow() {
        animating = false;
        removeCallbacks(frame);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        animating = visibility == VISIBLE;
        removeCallbacks(frame);
        if (animating) postOnAnimation(frame);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        clip.rewind();
        clip.addRoundRect(0f, 0f, w, h, corner, corner, Path.Direction.CW);
        clipReady = w > 0 && h > 0;
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;
        float t = (System.currentTimeMillis() - t0) / 1000f;

        float target = VoiceService.mouthLevel;
        if (VoiceService.ttsSpeakingPublic) {
            target = 0.42f + 0.38f * Math.abs(sin(t * 8.2f)) * (0.65f + 0.35f * sin(t * 2.1f));
        }
        smooth += (target - smooth) * 0.16f;
        if (smooth < 0f) smooth = 0f;
        else if (smooth > 1f) smooth = 1f;

        VoiceControls.State st = VoiceService.state;
        float iIdle = 0f, iConn = 0f, iListen = 0f, iSpeak = 0f, iRemind = 0f;
        if (st == VoiceControls.State.CONNECTING) {
            iConn = 1f;
        } else if (st == VoiceControls.State.REMINDING) {
            iRemind = 1f;
            if (VoiceService.ttsSpeakingPublic || smooth > 0.08f) iSpeak = 0.85f;
        } else if (st == VoiceControls.State.SESSION) {
            if (smooth > 0.045f) iSpeak = 1f;
            else iListen = 1f;
        } else {
            iIdle = 1f;
        }
        wIdle = lerp(wIdle, iIdle);
        wConn = lerp(wConn, iConn);
        wListen = lerp(wListen, iListen);
        wSpeak = lerp(wSpeak, iSpeak);
        wRemind = lerp(wRemind, iRemind);

        boolean clipped = mode == MODE_PREVIEW && clipReady;
        if (clipped) {
            cv.save();
            cv.clipPath(clip);
        }

        float breath = 1f + 0.018f * sin(t * 1.35f) * (0.35f + 0.65f * wIdle);
        breath += 0.012f * smooth * wSpeak;
        float bob = sin(t * 1.15f) * (h * 0.006f) * (wIdle + wListen * 0.6f);
        bob -= Math.abs(sin(t * 3.1f)) * (h * 0.008f) * wRemind;
        bob += Math.abs(sin(t * 5.4f)) * (h * 0.004f) * smooth * wSpeak;

        // Một tâm, một bán kính. Chừa đáy cho dòng trạng thái #F9C6DA ở FaceActivity.
        float availH = h - bottomReserve;
        if (availH < 8f) availH = h * 0.72f;
        float baseR = Math.min(w, availH) * 0.5f / OUTER * 0.94f;
        float avatarRadius = baseR * breath;
        float avatarCenterX = w * 0.5f;
        float avatarCenterY = availH * 0.5f;
        float pad = avatarRadius * 1.36f;
        if (pad > w * 0.5f || pad > availH * 0.5f) {
            avatarRadius = Math.min(w, availH) * 0.5f / 1.36f;
            pad = avatarRadius * 1.36f;
        }
        float minY = pad;
        float maxY = availH - pad;
        if (maxY < minY) {
            avatarCenterY = availH * 0.5f;
        } else if (avatarCenterY + bob < minY) {
            avatarCenterY = minY;
        } else if (avatarCenterY + bob > maxY) {
            avatarCenterY = maxY;
        } else {
            avatarCenterY += bob;
        }
        if (avatarRadius < 4f) {
            if (clipped) cv.restore();
            return;
        }

        drawHalo(cv, avatarCenterX, avatarCenterY, avatarRadius, t);
        drawSonar(cv, avatarCenterX, avatarCenterY, avatarRadius, t);
        drawOrbit(cv, avatarCenterX, avatarCenterY, avatarRadius, t);
        drawSparkles(cv, avatarCenterX, avatarCenterY, avatarRadius, t);
        drawBars(cv, avatarCenterX, avatarCenterY, avatarRadius, t);
        drawPortrait(cv, avatarCenterX, avatarCenterY, avatarRadius);
        drawBell(cv,
                avatarCenterX + cos(-0.8f) * avatarRadius * 1.18f,
                avatarCenterY + sin(-0.8f) * avatarRadius * 1.18f,
                avatarRadius * 0.068f, t);
        drawThinkDots(cv, avatarCenterX, avatarCenterY + avatarRadius * 1.30f,
                avatarRadius * 0.02f, t);

        if (clipped) cv.restore();
    }

    /** Ảnh trong suốt, cắt tròn bằng shader. Viền sáng nằm ngay sát mép ngoài. */
    private void drawPortrait(Canvas cv, float cx, float cy, float r) {
        if (faceShader != null && face.getWidth() > 0 && face.getHeight() > 0) {
            float bw = face.getWidth();
            float bh = face.getHeight();
            float scale = (r * 2f) / Math.max(bw, bh);
            float dw = bw * scale;
            float dh = bh * scale;
            shaderMx.setScale(scale, scale);
            shaderMx.postTranslate(cx - dw * 0.5f, cy - dh * 0.5f);
            faceShader.setLocalMatrix(shaderMx);
            cv.drawCircle(cx, cy, r, facePaint);
        } else {
            fill.setColor(0xFFF6B8D0);
            fill.setAlpha(255);
            cv.drawCircle(cx, cy, r * 0.72f, fill);
        }
        float rim = Math.max(density * 1.35f, r * 0.012f);
        stroke.setColor(0xFFF9C6DA);
        stroke.setAlpha(132);
        stroke.setStrokeWidth(rim);
        cv.drawCircle(cx, cy, r + rim * 0.5f, stroke);
        float glow = r * 0.05f;
        stroke.setAlpha(40);
        stroke.setStrokeWidth(glow);
        cv.drawCircle(cx, cy, r + rim + glow * 0.5f, stroke);
    }

    private void drawHalo(Canvas cv, float cx, float cy, float r, float t) {
        float pulse = 0.5f + 0.5f * sin(t * 1.6f);
        float speakBoost = 1f + smooth * 0.85f;
        float inner = r * 1.03f;
        ring(cv, cx, cy, inner, r * (0.09f + 0.03f * pulse), 0xFFF6C6A8,
                (int) (76 * wIdle * (0.65f + 0.35f * pulse)));
        ring(cv, cx, cy, inner, r * (0.07f + 0.025f * sin(t * 2.2f)), 0xFFC9B6F2,
                (int) (88 * wConn * (0.55f + 0.45f * (0.5f + 0.5f * sin(t * 2.4f)))));
        ring(cv, cx, cy, inner, r * 0.075f, 0xFF7EC8E3, (int) (96 * wListen));
        ring(cv, cx, cy, inner, r * (0.07f + smooth * 0.05f), 0xFFF27CA7,
                (int) (120 * wSpeak * speakBoost));
        ring(cv, cx, cy, r * 1.05f, r * (0.09f + 0.035f * pulse), 0xFFF2C14E,
                (int) (115 * wRemind * (0.7f + 0.3f * pulse)));
    }

    /** Vòng viền có mép trong đúng tại inner, nên không cắt vào mặt. */
    private void ring(Canvas cv, float cx, float cy, float inner, float thickness, int color, int alpha) {
        if (alpha < 2 || thickness < 0.5f) return;
        stroke.setColor(color);
        stroke.setAlpha(clampA(alpha));
        stroke.setStrokeWidth(thickness);
        cv.drawCircle(cx, cy, inner + thickness * 0.5f, stroke);
    }

    private void drawSonar(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wListen + wSpeak * 0.35f;
        if (amt < 0.02f) return;
        stroke.setColor(0xFF7EC8E3);
        for (int i = 0; i < RINGS; i++) {
            float p = frac(t * 0.45f + i / (float) RINGS);
            float rad = r * (1.04f + p * 0.30f);
            stroke.setStrokeWidth(r * 0.014f * (1f - p));
            stroke.setAlpha(clampA((int) (160 * (1f - p) * amt * (0.55f + smooth))));
            cv.drawCircle(cx, cy, rad, stroke);
        }
    }

    private void drawOrbit(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wConn;
        if (amt < 0.02f) return;
        float rad = r * 1.16f;
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad);
        stroke.setColor(0xFFD7C6FF);
        stroke.setStrokeWidth(r * 0.016f);
        stroke.setAlpha(clampA((int) (180 * amt)));
        float sweep = 70f + 20f * sin(t * 1.8f);
        cv.drawArc(oval, t * 70f, sweep, false, stroke);
        cv.drawArc(oval, t * 70f + 180f, sweep * 0.6f, false, stroke);
        fill.setColor(0xFFB7F3E3);
        for (int i = 0; i < ORBITS; i++) {
            float a = t * 1.4f + i * 6.2831855f / ORBITS;
            fill.setAlpha(clampA((int) (220 * amt)));
            cv.drawCircle(cx + cos(a) * rad, cy + sin(a) * rad, r * 0.02f, fill);
        }
    }

    private void drawSparkles(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wIdle * 0.9f + wRemind * 1f + wSpeak * 0.25f;
        if (amt < 0.02f) return;
        for (int i = 0; i < SPARKLES; i++) {
            float drift = t * (0.15f + (i % 3) * 0.05f);
            float ang = sparkAng[i] + drift;
            float u = (sparkRad[i] - 0.42f) / 0.35f;
            if (u < 0f) u = 0f;
            else if (u > 1f) u = 1f;
            float rad = r * (1.08f + 0.24f * u);
            float x = cx + cos(ang) * rad;
            float y = cy + sin(ang) * rad + sin(t * 0.7f + sparkPh[i]) * r * 0.02f;
            float tw = 0.5f + 0.5f * sin(t * 2.6f + sparkPh[i]);
            int color = (i % 3 == 0) ? 0xFFF2C14E : (i % 3 == 1) ? 0xFFF9C6DA : 0xFFB7F3E3;
            fill.setColor(color);
            fill.setAlpha(clampA((int) (200 * tw * amt)));
            cv.drawCircle(x, y, sparkSz[i] * (0.6f + 0.5f * tw), fill);
        }
    }

    private void drawBars(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wSpeak;
        if (amt < 0.02f) return;
        stroke.setColor(0xFFF6C6A8);
        stroke.setStrokeWidth(r * 0.018f);
        float base = r * 1.05f;
        float ang0 = 0.42f;
        float span = 3.1415926f - 0.84f;
        for (int i = 0; i < BARS; i++) {
            float ang = ang0 + i * (span / (BARS - 1));
            float hgt = r * (0.035f + barSeed[i] * smooth
                    * (0.10f + 0.08f * sin(t * (6f + barSeed[i] * 4f) + i)));
            float x1 = cx + cos(ang) * base;
            float y1 = cy + sin(ang) * base;
            float x2 = cx + cos(ang) * (base + hgt);
            float y2 = cy + sin(ang) * (base + hgt);
            stroke.setAlpha(clampA((int) (210 * amt)));
            cv.drawLine(x1, y1, x2, y2, stroke);
        }
    }

    private void drawBell(Canvas cv, float x, float y, float r, float t) {
        if (wRemind < 0.02f || r < 1f) return;
        cv.save();
        cv.rotate(sin(t * 8f) * 14f * wRemind, x, y - r);
        fill.setColor(0xFFF2C14E);
        fill.setAlpha(clampA((int) (230 * wRemind)));
        cv.drawCircle(x, y, r, fill);
        fill.setColor(0xFFFFF1C9);
        fill.setAlpha(clampA((int) (230 * wRemind)));
        cv.drawCircle(x, y - r * 0.15f, r * 0.45f, fill);
        fill.setColor(0xFFF27CA7);
        fill.setAlpha(clampA((int) (230 * wRemind)));
        cv.drawCircle(x, y + r * 0.72f, r * 0.22f, fill);
        cv.restore();
    }

    private void drawThinkDots(Canvas cv, float cx, float y, float r, float t) {
        if (wConn < 0.04f) return;
        for (int i = 0; i < 3; i++) {
            float tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 4.5f - i));
            fill.setColor(0xFFE4D4FF);
            fill.setAlpha(clampA((int) (240 * wConn * tw)));
            cv.drawCircle(cx + (i - 1) * r * 3.2f, y, r * (0.7f + 0.5f * tw), fill);
        }
    }

    private static float lerp(float cur, float target) {
        return cur + (target - cur) * 0.12f;
    }

    private static float sin(float v) {
        return (float) Math.sin(v);
    }

    private static float cos(float v) {
        return (float) Math.cos(v);
    }

    private static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    private static int clampA(int a) {
        if (a < 0) return 0;
        if (a > 255) return 255;
        return a;
    }
}
