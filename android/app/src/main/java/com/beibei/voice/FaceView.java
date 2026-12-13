package com.beibei.voice;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Chân dung Ly Ly (ảnh đất sét) trên nền đen, kèm hiệu ứng theo trạng thái.
 * Mọi Paint, Path, mảng toạ độ được tạo một lần. onDraw không cấp phát đối tượng mới.
 */
public class FaceView extends View {
    public static final int MODE_OLED = 0;
    public static final int MODE_PREVIEW = 1;

    private static final int SPARKLES = 18;
    private static final int BARS = 16;
    private static final int RINGS = 3;
    private static final int ORBITS = 7;
    private static final int CARD = 0xFF221826;

    private final int mode;
    private final Bitmap face;
    private final Paint bmp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final RectF oval = new RectF();
    private final Path clip = new Path();
    private final Path photoClip = new Path();
    private final float[] sparkAng = new float[SPARKLES];
    private final float[] sparkRad = new float[SPARKLES];
    private final float[] sparkPh = new float[SPARKLES];
    private final float[] sparkSz = new float[SPARKLES];
    private final float[] barSeed = new float[BARS];

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (!animating) return;
            invalidate();
            postOnAnimation(this);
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
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inScaled = false;
        Bitmap decoded = null;
        try {
            decoded = BitmapFactory.decodeResource(c.getResources(), R.drawable.lyly_face, opt);
        } catch (Exception ignored) { }
        face = decoded;
        float d = c.getResources().getDisplayMetrics().density;
        corner = 28f * d;
        bottomReserve = mode == MODE_OLED ? 168f * d : 6f * d;
        setBackgroundColor(mode == MODE_PREVIEW ? CARD : Color.BLACK);
        for (int i = 0; i < SPARKLES; i++) {
            sparkAng[i] = i * 0.79f;
            sparkRad[i] = 0.42f + (i % 6) * 0.07f;
            sparkPh[i] = i * 1.17f;
            sparkSz[i] = d * (1.6f + (i % 4) * 0.7f);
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

        VoiceService.State st = VoiceService.state;
        float iIdle = 0f, iConn = 0f, iListen = 0f, iSpeak = 0f, iRemind = 0f;
        if (st == VoiceService.State.CONNECTING) {
            iConn = 1f;
        } else if (st == VoiceService.State.REMINDING) {
            iRemind = 1f;
            if (VoiceService.ttsSpeakingPublic || smooth > 0.08f) iSpeak = 0.85f;
        } else if (st == VoiceService.State.SESSION) {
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

        float pad = mode == MODE_PREVIEW ? corner * 0.15f : 0f;
        float availW = w - pad * 2f;
        float availH = h - bottomReserve - pad;
        if (availH < 8f) availH = h * 0.7f;
        float breath = 1f + 0.018f * sin(t * 1.35f) * (0.35f + 0.65f * wIdle);
        breath += 0.012f * smooth * wSpeak;
        float bob = sin(t * 1.15f) * (h * 0.008f) * (wIdle + wListen * 0.6f);
        bob -= Math.abs(sin(t * 3.1f)) * (h * 0.012f) * wRemind;
        bob += Math.abs(sin(t * 5.4f)) * (h * 0.006f) * smooth * wSpeak;

        float dw;
        float dh;
        if (face != null) {
            float bw = face.getWidth();
            float bh = face.getHeight();
            float fit = Math.min(availW / bw, availH / bh) * breath;
            dw = bw * fit;
            dh = bh * fit;
        } else {
            dw = Math.min(availW, availH) * 0.72f * breath;
            dh = dw * 1.35f;
        }
        float left = (w - dw) / 2f;
        float top = pad + (availH - dh) / 2f + bob;
        dst.set(left, top, left + dw, top + dh);
        float cx = dst.centerX();
        float cy = dst.centerY();
        float reach = Math.max(dw, dh) * 0.52f;

        drawHalo(cv, cx, cy, reach, t);
        drawSonar(cv, cx, cy, reach, t);
        drawOrbit(cv, cx, cy, reach, t);
        drawSparkles(cv, cx, cy, reach, t);
        drawBars(cv, cx, cy, reach, t);

        if (face != null) {
            boolean roundPhoto = mode == MODE_PREVIEW;
            if (roundPhoto) {
                photoClip.rewind();
                float r = corner * 0.9f;
                photoClip.addRoundRect(dst, r, r, Path.Direction.CW);
                cv.save();
                cv.clipPath(photoClip);
            }
            cv.drawBitmap(face, null, dst, bmp);
            if (roundPhoto) cv.restore();
        } else {
            fill.setColor(0xFFF6B8D0);
            cv.drawCircle(cx, cy, dw * 0.28f, fill);
        }

        drawBell(cv, dst.right - dw * 0.08f, dst.top + dh * 0.12f, dw * 0.07f, t);
        drawThinkDots(cv, cx, dst.bottom - dh * 0.04f, dw * 0.018f, t);

        if (mode == MODE_PREVIEW) {
            // Viền sáng nhẹ hoà ảnh đen vào thẻ mận, không thành khối chữ nhật gắt.
            stroke.setColor(0xFFF6B8D0);
            stroke.setAlpha(70);
            stroke.setStrokeWidth(corner * 0.08f);
            cv.drawRoundRect(dst, corner * 0.85f, corner * 0.85f, stroke);
        }
        if (clipped) cv.restore();
    }

    private void drawHalo(Canvas cv, float cx, float cy, float reach, float t) {
        float pulse = 0.5f + 0.5f * sin(t * 1.6f);
        float speakBoost = 1f + smooth * 0.85f;
        int aIdle = (int) (70 * wIdle * (0.65f + 0.35f * pulse));
        int aConn = (int) (80 * wConn * (0.6f + 0.4f * sin(t * 2.4f)));
        int aListen = (int) (90 * wListen);
        int aSpeak = (int) (120 * wSpeak * speakBoost);
        int aRemind = (int) (110 * wRemind * (0.7f + 0.3f * pulse));
        fill.setColor(0xFFF6C6A8);
        fill.setAlpha(clampA(aIdle + aRemind / 2));
        cv.drawCircle(cx, cy, reach * (1.05f + 0.04f * pulse), fill);
        fill.setColor(0xFFC9B6F2);
        fill.setAlpha(clampA(aConn));
        cv.drawCircle(cx, cy, reach * (0.98f + 0.06f * sin(t * 2.2f)), fill);
        fill.setColor(0xFF7EC8E3);
        fill.setAlpha(clampA(aListen));
        cv.drawCircle(cx, cy, reach * 1.02f, fill);
        fill.setColor(0xFFF27CA7);
        fill.setAlpha(clampA(aSpeak));
        cv.drawCircle(cx, cy, reach * (0.92f + smooth * 0.22f), fill);
        fill.setColor(0xFFF2C14E);
        fill.setAlpha(clampA((int) (aSpeak * 0.55f + aRemind * 0.7f)));
        cv.drawCircle(cx, cy, reach * (0.78f + smooth * 0.12f), fill);
    }

    private void drawSonar(Canvas cv, float cx, float cy, float reach, float t) {
        float amt = wListen + wSpeak * 0.35f;
        if (amt < 0.02f) return;
        stroke.setColor(0xFF7EC8E3);
        for (int i = 0; i < RINGS; i++) {
            float p = frac(t * 0.45f + i / (float) RINGS);
            float rad = reach * (0.55f + p * 0.7f);
            stroke.setStrokeWidth(reach * 0.012f * (1f - p));
            stroke.setAlpha(clampA((int) (160 * (1f - p) * amt * (0.55f + smooth))));
            cv.drawCircle(cx, cy, rad, stroke);
        }
    }

    private void drawOrbit(Canvas cv, float cx, float cy, float reach, float t) {
        float amt = wConn;
        if (amt < 0.02f) return;
        float rad = reach * 0.92f;
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad);
        stroke.setColor(0xFFD7C6FF);
        stroke.setStrokeWidth(reach * 0.018f);
        stroke.setAlpha(clampA((int) (180 * amt)));
        float sweep = 70f + 20f * sin(t * 1.8f);
        cv.drawArc(oval, t * 70f, sweep, false, stroke);
        cv.drawArc(oval, t * 70f + 180f, sweep * 0.6f, false, stroke);
        fill.setColor(0xFFB7F3E3);
        for (int i = 0; i < ORBITS; i++) {
            float a = t * 1.4f + i * 6.2831855f / ORBITS;
            float ox = cx + cos(a) * rad;
            float oy = cy + sin(a) * rad * 0.92f;
            fill.setAlpha(clampA((int) (220 * amt)));
            cv.drawCircle(ox, oy, reach * 0.018f, fill);
        }
        float dotY = cy + reach * 0.15f;
        for (int i = 0; i < 3; i++) {
            float tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * 5f - i * 0.7f));
            fill.setColor(0xFFF9C6DA);
            fill.setAlpha(clampA((int) (230 * amt * tw)));
            cv.drawCircle(cx + (i - 1) * reach * 0.09f, dotY, reach * 0.02f, fill);
        }
    }

    private void drawSparkles(Canvas cv, float cx, float cy, float reach, float t) {
        float amt = wIdle * 0.9f + wRemind * 1f + wSpeak * 0.25f;
        if (amt < 0.02f) return;
        for (int i = 0; i < SPARKLES; i++) {
            float drift = t * (0.15f + (i % 3) * 0.05f);
            float ang = sparkAng[i] + drift;
            float rad = reach * sparkRad[i];
            float x = cx + cos(ang) * rad;
            float y = cy + sin(ang * 0.85f) * rad * 0.72f
                    + sin(t * 0.7f + sparkPh[i]) * reach * 0.08f;
            float tw = 0.5f + 0.5f * sin(t * 2.6f + sparkPh[i]);
            int color = (i % 3 == 0) ? 0xFFF2C14E : (i % 3 == 1) ? 0xFFF9C6DA : 0xFFB7F3E3;
            fill.setColor(color);
            fill.setAlpha(clampA((int) (200 * tw * amt)));
            cv.drawCircle(x, y, sparkSz[i] * (0.6f + 0.5f * tw), fill);
        }
    }

    private void drawBars(Canvas cv, float cx, float cy, float reach, float t) {
        float amt = wSpeak;
        if (amt < 0.02f) return;
        stroke.setColor(0xFFF6C6A8);
        stroke.setStrokeWidth(reach * 0.02f);
        float base = reach * 0.62f;
        for (int i = 0; i < BARS; i++) {
            float ang = -1.15f + i * (2.3f / (BARS - 1));
            float hgt = reach * (0.06f + barSeed[i] * smooth * (0.55f + 0.45f * sin(t * (6f + barSeed[i] * 4f) + i)));
            float x1 = cx + cos(ang) * base;
            float y1 = cy + sin(ang) * base * 0.78f;
            float x2 = cx + cos(ang) * (base + hgt);
            float y2 = cy + sin(ang) * (base + hgt) * 0.78f;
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
        cv.drawCircle(x, y - r * 0.15f, r * 0.45f, fill);
        fill.setColor(0xFFF27CA7);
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
