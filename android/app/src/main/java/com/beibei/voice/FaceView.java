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
import android.view.MotionEvent;
import android.view.View;

/**
 * Khuôn mặt và hệ hiệu ứng biểu cảm thời gian thực của Ly Ly:
 * - Giữ chân dung chibi độ nét cao cắt tròn bằng BitmapShader trên nền tối bảo vệ AMOLED.
 * - Biểu cảm khuôn mặt hòa quyện theo đúng tỷ lệ mặt (chớp mắt tự nhiên, mắt ngủ trăng khuyết
 *   khi dừng, khẩu hình miệng cử động theo biên độ giọng nói, má hồng rạng rỡ, ánh sao trong mắt
 *   khi lắng nghe, nghiêng đầu tò mò/gật nhịp khi nói).
 * - Hiệu ứng đa trạng thái: hào quang mềm đa tầng, vòng sóng phổ âm thanh 24 thanh phản hồi
 *   cả giọng người dùng (micLevel) lẫn giọng Ly Ly (mouthLevel), quỹ đạo kết nối & bong bóng
 *   suy nghĩ, chuông nhắc lịch tỏa sóng, chữ Zzz khi ngủ và hiệu ứng chạm tỏa vòng sóng.
 * - Mọi Paint, Path, Matrix, RectF cấp phát một lần duy nhất; onDraw không tạo rác GC.
 */
public class FaceView extends View {
    public static final int MODE_OLED = 0;
    public static final int MODE_PREVIEW = 1;

    private static final int SPARKLES = 22;
    private static final int BARS = 24;
    private static final int RINGS = 3;
    private static final int ORBITS = 8;
    private static final float OUTER = 1.42f;

    private final int mode;
    private final float density;
    private final Bitmap face;
    private final BitmapShader faceShader;
    private final Matrix shaderMx = new Matrix();
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Path clip = new Path();
    private final Path lidPath = new Path();
    private final float[] sparkAng = new float[SPARKLES];
    private final float[] sparkRad = new float[SPARKLES];
    private final float[] sparkPh = new float[SPARKLES];
    private final float[] sparkSz = new float[SPARKLES];
    private final float[] barSeed = new float[BARS];
    private final float[] barSmooth = new float[BARS];

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (!animating) return;
            if (getWindowVisibility() == VISIBLE && isShown()) {
                invalidate();
                postDelayed(this, mode == MODE_PREVIEW ? 33L : 16L);
            } else {
                postDelayed(this, 200L);
            }
        }
    };

    private boolean animating;
    private long t0;
    private float corner;
    private float bottomReserve;
    private float smoothSpeak;
    private float smoothMic;
    private float wSleep;
    private float wIdle = 1f;
    private float wConn;
    private float wThink;
    private float wListen;
    private float wSpeak;
    private float wRemind;
    private float headTilt;
    private boolean clipReady;

    // Chạm tương tác tỏa sóng nhẹ
    private float rippleX;
    private float rippleY;
    private float rippleAge = 99f;
    private long rippleStartMs;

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
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);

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
        bottomReserve = mode == MODE_OLED ? 184f * density : 8f * density;
        setBackgroundColor(mode == MODE_PREVIEW ? Color.TRANSPARENT : Color.BLACK);

        for (int i = 0; i < SPARKLES; i++) {
            sparkAng[i] = i * 0.71f;
            sparkRad[i] = 0.42f + (i % 7) * 0.06f;
            sparkPh[i] = i * 1.13f;
            sparkSz[i] = density * (1.5f + (i % 4) * 0.65f);
        }
        for (int i = 0; i < BARS; i++) {
            barSeed[i] = 0.42f + (i % 5) * 0.13f;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            rippleX = event.getX();
            rippleY = event.getY();
            rippleStartMs = System.currentTimeMillis();
            rippleAge = 0f;
            invalidate();
        }
        return super.onTouchEvent(event);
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
        long nowMs = System.currentTimeMillis();
        float t = (nowMs - t0) / 1000f;

        float targetSpeak = VoiceService.mouthLevel;
        if (VoiceService.ttsSpeakingPublic) {
            targetSpeak = 0.42f + 0.40f * Math.abs(sin(t * 8.4f)) * (0.65f + 0.35f * sin(t * 2.3f));
        }
        smoothSpeak += (targetSpeak - smoothSpeak) * (targetSpeak > smoothSpeak ? 0.34f : 0.18f);
        smoothSpeak = clamp01(smoothSpeak);

        float targetMic = VoiceService.micLevel;
        smoothMic += (targetMic - smoothMic) * (targetMic > smoothMic ? 0.32f : 0.16f);
        smoothMic = clamp01(smoothMic);

        VoiceControls.State st = VoiceService.state;
        float iSleep = 0f, iIdle = 0f, iConn = 0f, iThink = 0f, iListen = 0f, iSpeak = 0f, iRemind = 0f;
        if (st == VoiceControls.State.STOPPED || st == VoiceControls.State.STOPPING) {
            iSleep = 1f;
        } else if (st == VoiceControls.State.CONNECTING || st == VoiceControls.State.LOADING) {
            iConn = 1f;
        } else if (st == VoiceControls.State.REMINDING) {
            iRemind = 1f;
            if (VoiceService.ttsSpeakingPublic || smoothSpeak > 0.06f) iSpeak = 0.9f;
        } else if (st == VoiceControls.State.SESSION) {
            if (smoothSpeak > 0.045f) {
                iSpeak = 1f;
            } else if (VoiceService.isThinking) {
                iThink = 1f;
            } else {
                iListen = 1f;
            }
        } else {
            iIdle = 1f;
        }
        wSleep = lerp(wSleep, iSleep);
        wIdle = lerp(wIdle, iIdle);
        wConn = lerp(wConn, iConn);
        wThink = lerp(wThink, iThink);
        wListen = lerp(wListen, iListen);
        wSpeak = lerp(wSpeak, iSpeak);
        wRemind = lerp(wRemind, iRemind);

        // Góc nghiêng đầu biểu cảm theo trạng thái
        float targetTilt = sin(t * 0.9f) * 1.4f * wIdle
                + (3.8f * sin(t * 1.4f) + smoothMic * 3.6f) * wListen
                + (sin(t * 3.6f) * (1.8f + smoothSpeak * 3.2f)) * wSpeak
                + (-5.2f + sin(t * 1.1f) * 1.6f) * (wThink + wConn * 0.6f)
                + (sin(t * 5.2f) * 4.5f) * wRemind
                + (-2.5f + sin(t * 0.55f) * 1.0f) * wSleep;
        headTilt += (targetTilt - headTilt) * 0.12f;

        boolean clipped = mode == MODE_PREVIEW && clipReady;
        if (clipped) {
            cv.save();
            cv.clipPath(clip);
        }

        // Hơi thở + nhịp nảy tự nhiên
        float breath = 1f + 0.016f * sin(t * 1.35f) * (0.4f + 0.6f * (wIdle + wSleep));
        breath += 0.018f * smoothSpeak * wSpeak;
        breath += 0.014f * smoothMic * wListen;
        float bob = sin(t * 1.15f) * (h * 0.006f) * (wIdle + wListen * 0.7f);
        bob += sin(t * 0.65f) * (h * 0.004f) * wSleep;
        bob -= Math.abs(sin(t * 3.3f)) * (h * 0.010f) * wRemind;
        bob -= Math.abs(sin(t * 5.6f)) * (h * 0.006f) * smoothSpeak * wSpeak;

        float availH = h - bottomReserve;
        if (availH < 8f) availH = h * 0.72f;
        float baseR = Math.min(w, availH) * 0.5f / OUTER * 0.94f;
        float avatarRadius = baseR * breath;
        float cx = w * 0.5f;
        float cy = availH * 0.5f + (mode == MODE_OLED ? 10f * density : 0f);
        float pad = avatarRadius * 1.38f;
        if (pad > w * 0.5f || pad > availH * 0.5f) {
            avatarRadius = Math.min(w, availH) * 0.5f / 1.38f;
            pad = avatarRadius * 1.38f;
        }
        float minY = pad;
        float maxY = availH - pad;
        if (maxY < minY) {
            cy = availH * 0.5f;
        } else if (cy + bob < minY) {
            cy = minY;
        } else if (cy + bob > maxY) {
            cy = maxY;
        } else {
            cy += bob;
        }
        if (avatarRadius < 4f) {
            if (clipped) cv.restore();
            return;
        }

        // Lớp nền hào quang & hiệu ứng sóng âm xung quanh khuôn mặt
        drawHalo(cv, cx, cy, avatarRadius, t);
        drawSonar(cv, cx, cy, avatarRadius, t);
        drawOrbit(cv, cx, cy, avatarRadius, t);
        drawVisualizerBars(cv, cx, cy, avatarRadius, t);
        drawSparkles(cv, cx, cy, avatarRadius, t);

        // Lớp chân dung + biểu cảm sống động (nghiêng đầu đồng bộ với mắt/miệng/má)
        cv.save();
        cv.rotate(headTilt, cx, cy);
        drawPortraitAndExpressions(cv, cx, cy, avatarRadius, t);
        cv.restore();

        // Biểu tượng cảm xúc bên ngoài (chuông nhắc, bong bóng suy nghĩ, chữ Zzz ngủ)
        drawBell(cv,
                cx + cos(-0.72f) * avatarRadius * 1.22f,
                cy + sin(-0.72f) * avatarRadius * 1.22f,
                avatarRadius * 0.074f, t);
        drawThoughtBubble(cv,
                cx + avatarRadius * 0.98f,
                cy - avatarRadius * 0.92f,
                avatarRadius * 0.085f, t);
        drawSleepZzz(cv, cx + avatarRadius * 0.86f, cy - avatarRadius * 0.72f, avatarRadius, t);
        drawTouchRipple(cv, nowMs, avatarRadius);

        if (clipped) cv.restore();
    }

    /** Vẽ chân dung Ly Ly kèm biểu cảm mắt (chớp/ngủ/lấp lánh), má hồng và khẩu hình miệng. */
    private void drawPortraitAndExpressions(Canvas cv, float cx, float cy, float r, float t) {
        float dw = r * 2f;
        float dh = r * 2f;
        if (faceShader != null && face.getWidth() > 0 && face.getHeight() > 0) {
            float bw = face.getWidth();
            float bh = face.getHeight();
            float scale = (r * 2f) / Math.max(bw, bh);
            dw = bw * scale;
            dh = bh * scale;
            shaderMx.setScale(scale, scale);
            shaderMx.postTranslate(cx - dw * 0.5f, cy - dh * 0.5f);
            faceShader.setLocalMatrix(shaderMx);
            cv.drawCircle(cx, cy, r, facePaint);

            // Lớp biểu cảm phủ tinh tế theo đúng tọa độ tỷ lệ của lyly_face.webp
            drawDynamicBlush(cv, cx, cy, dw, dh);
            drawDynamicMouth(cv, cx, cy, dw, dh, t);
            drawDynamicEyes(cv, cx, cy, dw, dh, t);

            // Dịu nhẹ độ sáng khi ở chế độ ngủ (STOPPED)
            if (wSleep > 0.04f) {
                fill.setColor(0xFF120A18);
                fill.setAlpha(clampA((int) (96 * wSleep)));
                cv.drawCircle(cx, cy, r, fill);
            }
        } else {
            fill.setColor(0xFFF6B8D0);
            fill.setAlpha(255);
            cv.drawCircle(cx, cy, r * 0.72f, fill);
        }

        // Viền phát sáng đổi màu tinh tế theo trạng thái
        int rimColor = wSpeak > 0.45f ? 0xFFF27CA7
                : wListen > 0.45f ? 0xFF7FE3C3
                : (wThink + wConn) > 0.45f ? 0xFFD7C6FF
                : wRemind > 0.45f ? 0xFFF2C14E
                : wSleep > 0.45f ? 0xFF8C7394
                : 0xFFF9C6DA;
        float rim = Math.max(density * 1.6f, r * 0.015f);
        stroke.setColor(rimColor);
        stroke.setAlpha(clampA((int) (145 + 85 * (wSpeak * smoothSpeak + wListen * smoothMic))));
        stroke.setStrokeWidth(rim);
        cv.drawCircle(cx, cy, r + rim * 0.5f, stroke);

        float glow = r * (0.048f + 0.025f * (smoothSpeak * wSpeak + smoothMic * wListen));
        stroke.setAlpha(clampA((int) (46 + 40 * (wSpeak + wListen + wRemind))));
        stroke.setStrokeWidth(glow);
        cv.drawCircle(cx, cy, r + rim + glow * 0.5f, stroke);
    }

    /** Ửng má hồng tăng nhẹ khi Ly Ly vui, nói chuyện, nghe giọng nói hoặc nhắc lịch. */
    private void drawDynamicBlush(Canvas cv, float cx, float cy, float dw, float dh) {
        float boost = wSpeak * (0.35f + 0.65f * smoothSpeak)
                + wListen * (0.25f + 0.55f * smoothMic)
                + wRemind * 0.5f;
        if (boost < 0.08f) return;
        float bx = dw * 0.135f;
        float by = cy + dh * 0.095f;
        float rx = dw * 0.052f;
        float ry = dh * 0.032f;
        fill.setColor(0xFFFF7A9E);
        fill.setAlpha(clampA((int) (58 * clamp01(boost))));
        oval.set(cx - bx - rx, by - ry, cx - bx + rx, by + ry);
        cv.drawOval(oval, fill);
        oval.set(cx + bx - rx, by - ry, cx + bx + rx, by + ry);
        cv.drawOval(oval, fill);
    }

    /** Khẩu hình miệng cử động nhịp nhàng theo biên độ tiếng Ly Ly đang nói. */
    private void drawDynamicMouth(Canvas cv, float cx, float cy, float dw, float dh, float t) {
        float speakAmt = wSpeak * smoothSpeak;
        if (speakAmt < 0.05f && wSleep < 0.25f) return;
        float mx = cx;
        float my = cy + dh * 0.126f;

        if (wSleep >= 0.25f && speakAmt < 0.05f) {
            // Khi ngủ: che miệng mở thành nụ cười mỉm bình yên
            float rx = dw * 0.050f;
            float ry = dh * 0.036f;
            fill.setColor(0xFFF3C6A5);
            fill.setAlpha(clampA((int) (235 * wSleep)));
            oval.set(mx - rx, my - ry, mx + rx, my + ry);
            cv.drawOval(oval, fill);
            stroke.setColor(0xFF9E5A58);
            stroke.setAlpha(clampA((int) (210 * wSleep)));
            stroke.setStrokeWidth(Math.max(1.5f * density, dw * 0.008f));
            oval.set(mx - rx * 0.55f, my - ry * 0.25f, mx + rx * 0.55f, my + ry * 0.45f);
            cv.drawArc(oval, 15f, 150f, false, stroke);
            return;
        }

        // Nhịp mấp máy tự nhiên (kết hợp biên độ thực + sóng âm tiết nhỏ)
        float syllable = 0.65f + 0.35f * Math.abs(sin(t * 14.5f));
        float open = clamp01(speakAmt * 1.25f * syllable);
        float coverW = dw * 0.052f;
        float coverH = dh * 0.038f;
        // Làm mờ nhẹ nền miệng tĩnh trước khi vẽ khẩu hình động
        fill.setColor(0xFFF2C5A4);
        fill.setAlpha(clampA((int) (190 * clamp01(wSpeak))));
        oval.set(mx - coverW, my - coverH * 0.85f, mx + coverW, my + coverH);
        cv.drawOval(oval, fill);

        float rx = dw * (0.032f + 0.022f * open);
        float ry = dh * (0.012f + 0.032f * open);
        fill.setColor(0xFF7A2438);
        fill.setAlpha(clampA((int) (235 * clamp01(wSpeak))));
        oval.set(mx - rx, my - ry * 0.7f, mx + rx, my + ry);
        cv.drawOval(oval, fill);

        // Lưỡi hồng mềm bên trong khi mở miệng rộng
        if (open > 0.22f) {
            fill.setColor(0xFFF28CA2);
            fill.setAlpha(clampA((int) (220 * clamp01((open - 0.15f) * 1.3f))));
            oval.set(mx - rx * 0.68f, my + ry * 0.05f, mx + rx * 0.68f, my + ry * 0.92f);
            cv.drawOval(oval, fill);
        }
    }

    /** Chớp mắt tự nhiên, nhắm mắt dịu khi ngủ, và ánh sao lấp lánh trong mắt khi lắng nghe. */
    private void drawDynamicEyes(Canvas cv, float cx, float cy, float dw, float dh, float t) {
        float exOff = dw * 0.110f;
        float ey = cy + dh * 0.004f;
        float erx = dw * 0.068f;
        float ery = dh * 0.068f;

        // Tính độ nhắm mắt (0 = mở, 1 = nhắm kín): chớp tự nhiên mỗi ~4.2s, đôi khi chớp đúp
        float blink = computeBlink(t);
        float closeAmt = Math.max(blink, wSleep);

        if (closeAmt > 0.04f) {
            drawEyelid(cv, cx - exOff, ey, erx, ery, closeAmt, true);
            drawEyelid(cv, cx + exOff, ey, erx, ery, closeAmt, false);
        }

        // Ánh sao long lanh trong mắt khi đang nghe người dùng nói hoặc đang vui
        float sparkleAmt = (1f - closeAmt) * (wListen * (0.45f + 0.55f * smoothMic) + wRemind * 0.7f);
        if (sparkleAmt > 0.12f) {
            float tw = 0.65f + 0.35f * sin(t * 6.5f);
            float starR = dw * 0.015f * tw;
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(clampA((int) (215 * sparkleAmt)));
            drawFourPointStar(cv, cx - exOff - erx * 0.26f, ey - ery * 0.28f, starR);
            drawFourPointStar(cv, cx + exOff - erx * 0.26f, ey - ery * 0.28f, starR);
        }
    }

    private void drawEyelid(Canvas cv, float ex, float ey, float rx, float ry, float amt, boolean left) {
        float coverH = ry * 2.08f * amt;
        float top = ey - ry * 1.04f;
        // Mí mắt trên màu da ấm che mượt từ trên xuống
        fill.setColor(0xFFF3C7A6);
        fill.setAlpha(clampA((int) (245 * clamp01(amt * 1.25f))));
        oval.set(ex - rx * 1.08f, top, ex + rx * 1.08f, top + coverH);
        cv.drawOval(oval, fill);

        // Đường cong lông mi khi gần nhắm hoặc đang ngủ
        if (amt > 0.45f) {
            float lashY = top + coverH * 0.68f;
            stroke.setColor(0xFF4A2B1D);
            stroke.setAlpha(clampA((int) (235 * clamp01((amt - 0.4f) * 1.8f))));
            stroke.setStrokeWidth(Math.max(1.8f * density, rx * 0.14f));
            lidPath.rewind();
            lidPath.moveTo(ex - rx * 0.78f, lashY);
            lidPath.quadTo(ex, lashY + ry * (wSleep > 0.4f ? 0.36f : 0.18f), ex + rx * 0.78f, lashY);
            cv.drawPath(lidPath, stroke);
            // Đuôi mi cong nhẹ ở khóe ngoài
            float tipX = left ? ex - rx * 0.90f : ex + rx * 0.90f;
            cv.drawLine(left ? ex - rx * 0.74f : ex + rx * 0.74f, lashY, tipX, lashY - ry * 0.10f, stroke);
        }
    }

    private static float computeBlink(float t) {
        float cycle = 4.3f;
        float u = t % cycle;
        float b1 = blinkPulse(u, 3.65f, 0.17f);
        // Mỗi chu kỳ thứ 3 chớp đúp dễ thương
        float b2 = (((int) (t / cycle)) % 3 == 1) ? blinkPulse(u, 3.92f, 0.15f) : 0f;
        return Math.max(b1, b2);
    }

    private static float blinkPulse(float u, float center, float halfWidth) {
        float d = Math.abs(u - center);
        if (d >= halfWidth) return 0f;
        float p = 1f - d / halfWidth;
        return p * p * (3f - 2f * p);
    }

    private void drawHalo(Canvas cv, float cx, float cy, float r, float t) {
        float pulse = 0.5f + 0.5f * sin(t * 1.7f);
        float speakBoost = 1f + smoothSpeak * 0.95f;
        float micBoost = 1f + smoothMic * 0.85f;
        float inner = r * 1.03f;

        ring(cv, cx, cy, inner, r * (0.085f + 0.03f * pulse), 0xFFF6C6A8,
                (int) (78 * wIdle * (0.65f + 0.35f * pulse)));
        ring(cv, cx, cy, inner, r * (0.06f + 0.02f * pulse), 0xFF7B5B8A,
                (int) (42 * wSleep * (0.6f + 0.4f * pulse)));
        ring(cv, cx, cy, inner, r * (0.08f + 0.028f * sin(t * 2.4f)), 0xFFC9B6F2,
                (int) (96 * (wConn + wThink) * (0.6f + 0.4f * (0.5f + 0.5f * sin(t * 2.6f)))));
        ring(cv, cx, cy, inner, r * (0.08f + smoothMic * 0.055f), 0xFF7FE3C3,
                (int) (108 * wListen * micBoost));
        ring(cv, cx, cy, inner, r * (0.085f + smoothSpeak * 0.065f), 0xFFF27CA7,
                (int) (126 * wSpeak * speakBoost));
        ring(cv, cx, cy, r * 1.05f, r * (0.095f + 0.04f * pulse), 0xFFF2C14E,
                (int) (120 * wRemind * (0.7f + 0.3f * pulse)));
    }

    private void ring(Canvas cv, float cx, float cy, float inner, float thickness, int color, int alpha) {
        if (alpha < 2 || thickness < 0.5f) return;
        stroke.setColor(color);
        stroke.setAlpha(clampA(alpha));
        stroke.setStrokeWidth(thickness);
        cv.drawCircle(cx, cy, inner + thickness * 0.5f, stroke);
    }

    /** Vòng sóng sonar lan tỏa theo giọng nói người dùng và lời đáp của Ly Ly. */
    private void drawSonar(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wListen + wSpeak * 0.55f + wRemind * 0.5f;
        if (amt < 0.02f) return;
        int color = wRemind > 0.4f ? 0xFFF2C14E : wSpeak > 0.5f ? 0xFFF9A8C9 : 0xFF7FE3C3;
        float energy = Math.max(smoothMic * wListen, smoothSpeak * wSpeak);
        stroke.setColor(color);
        for (int i = 0; i < RINGS; i++) {
            float p = frac(t * (0.48f + 0.25f * energy) + i / (float) RINGS);
            float rad = r * (1.04f + p * (0.32f + 0.08f * energy));
            stroke.setStrokeWidth(r * 0.016f * (1f - p));
            stroke.setAlpha(clampA((int) (165 * (1f - p) * amt * (0.45f + 0.85f * energy))));
            cv.drawCircle(cx, cy, rad, stroke);
        }
    }

    /** Quỹ đạo xoay ngược chiều khi đang kết nối hoặc suy nghĩ. */
    private void drawOrbit(Canvas cv, float cx, float cy, float r, float t) {
        float amt = Math.min(1f, wConn + wThink * 0.85f);
        if (amt < 0.02f) return;
        float rad = r * 1.18f;
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad);
        stroke.setColor(0xFFD7C6FF);
        stroke.setStrokeWidth(r * 0.017f);
        stroke.setAlpha(clampA((int) (190 * amt)));
        float sweep = 78f + 22f * sin(t * 2.0f);
        cv.drawArc(oval, t * 82f, sweep, false, stroke);
        cv.drawArc(oval, t * 82f + 180f, sweep * 0.65f, false, stroke);

        float rad2 = r * 1.26f;
        oval.set(cx - rad2, cy - rad2, cx + rad2, cy + rad2);
        stroke.setColor(0xFF7FE3C3);
        stroke.setStrokeWidth(r * 0.011f);
        stroke.setAlpha(clampA((int) (125 * amt)));
        cv.drawArc(oval, -t * 58f, 56f, false, stroke);

        fill.setColor(0xFFB7F3E3);
        for (int i = 0; i < ORBITS; i++) {
            float a = t * 1.55f + i * 6.2831855f / ORBITS;
            fill.setAlpha(clampA((int) (225 * amt)));
            cv.drawCircle(cx + cos(a) * rad, cy + sin(a) * rad, r * 0.020f, fill);
        }
    }

    /** 24 thanh phổ sóng âm vòng cung đối xứng phản hồi mượt theo giọng nói. */
    private void drawVisualizerBars(Canvas cv, float cx, float cy, float r, float t) {
        float amt = Math.min(1f, wSpeak + wListen * (0.25f + 0.75f * smoothMic));
        if (amt < 0.02f) return;
        boolean speakingMode = wSpeak >= wListen;
        int colorA = speakingMode ? 0xFFF27CA7 : 0xFF7FE3C3;
        int colorB = speakingMode ? 0xFFFFD1A9 : 0xFF8FD3F4;
        float drive = speakingMode ? smoothSpeak : Math.max(0.12f, smoothMic);

        stroke.setStrokeWidth(r * 0.019f);
        float base = r * 1.06f;
        float ang0 = 0.30f;
        float span = 3.1415926f - 0.60f;
        for (int i = 0; i < BARS; i++) {
            // Đối xứng từ giữa ra hai bên cho cảm giác equalizer âm nhạc mềm mại
            float sym = 1f - Math.abs((i - (BARS - 1) * 0.5f) / (BARS * 0.5f));
            float wave = 0.55f + 0.45f * sin(t * (7.2f + barSeed[i] * 5f) + i * 0.65f);
            float target = (0.028f + (0.045f + 0.145f * sym * barSeed[i]) * drive * wave);
            barSmooth[i] += (target - barSmooth[i]) * 0.32f;

            float ang = ang0 + i * (span / (BARS - 1));
            float hgt = r * barSmooth[i];
            float x1 = cx + cos(ang) * base;
            float y1 = cy + sin(ang) * base;
            float x2 = cx + cos(ang) * (base + hgt);
            float y2 = cy + sin(ang) * (base + hgt);
            stroke.setColor((i & 1) == 0 ? colorA : colorB);
            stroke.setAlpha(clampA((int) (220 * amt)));
            cv.drawLine(x1, y1, x2, y2, stroke);
        }
    }

    /** Hạt sao lấp lánh trôi quanh khuôn mặt. */
    private void drawSparkles(Canvas cv, float cx, float cy, float r, float t) {
        float amt = wIdle * 0.9f + wRemind * 1f + wSpeak * (0.45f + 0.55f * smoothSpeak)
                + wListen * (0.35f + 0.45f * smoothMic) + wThink * 0.65f;
        if (amt < 0.02f) return;
        for (int i = 0; i < SPARKLES; i++) {
            float drift = t * (0.14f + (i % 3) * 0.06f);
            float ang = sparkAng[i] + drift;
            float u = clamp01((sparkRad[i] - 0.42f) / 0.36f);
            float rad = r * (1.09f + 0.27f * u);
            float x = cx + cos(ang) * rad;
            float y = cy + sin(ang) * rad + sin(t * 0.8f + sparkPh[i]) * r * 0.022f;
            float tw = 0.45f + 0.55f * sin(t * 2.8f + sparkPh[i]);
            int color = (i % 3 == 0) ? 0xFFF2C14E : (i % 3 == 1) ? 0xFFF9C6DA : 0xFF7FE3C3;
            fill.setColor(color);
            fill.setAlpha(clampA((int) (210 * tw * amt)));
            if ((i % 4) == 0) {
                drawFourPointStar(cv, x, y, sparkSz[i] * (0.9f + 0.55f * tw));
            } else {
                cv.drawCircle(x, y, sparkSz[i] * (0.55f + 0.45f * tw), fill);
            }
        }
    }

    private void drawFourPointStar(Canvas cv, float x, float y, float s) {
        lidPath.rewind();
        lidPath.moveTo(x, y - s);
        lidPath.quadTo(x, y, x + s, y);
        lidPath.quadTo(x, y, x, y + s);
        lidPath.quadTo(x, y, x - s, y);
        lidPath.quadTo(x, y, x, y - s);
        lidPath.close();
        cv.drawPath(lidPath, fill);
    }

    /** Chuông vàng rung lắc kèm sóng rung khi đến giờ nhắc lịch. */
    private void drawBell(Canvas cv, float x, float y, float r, float t) {
        if (wRemind < 0.02f || r < 1f) return;
        float swing = sin(t * 9.5f) * 18f * wRemind;
        cv.save();
        cv.rotate(swing, x, y - r);
        fill.setColor(0xFFF2C14E);
        fill.setAlpha(clampA((int) (240 * wRemind)));
        cv.drawCircle(x, y, r, fill);
        fill.setColor(0xFFFFF1C9);
        fill.setAlpha(clampA((int) (235 * wRemind)));
        cv.drawCircle(x, y - r * 0.16f, r * 0.46f, fill);
        fill.setColor(0xFFF27CA7);
        fill.setAlpha(clampA((int) (240 * wRemind)));
        cv.drawCircle(x, y + r * 0.74f, r * 0.24f, fill);
        cv.restore();

        // Hai vòng sóng nhỏ phát ra từ chuông
        stroke.setColor(0xFFFFE599);
        stroke.setStrokeWidth(Math.max(1.4f * density, r * 0.14f));
        float p = frac(t * 1.4f);
        stroke.setAlpha(clampA((int) (185 * (1f - p) * wRemind)));
        cv.drawCircle(x, y, r * (1.25f + p * 0.9f), stroke);
    }

    /** Bong bóng suy nghĩ 3 chấm nổi phía trên bên phải khi kết nối hoặc đang nghĩ sâu. */
    private void drawThoughtBubble(Canvas cv, float x, float y, float r, float t) {
        float amt = Math.min(1f, wThink + wConn * 0.9f);
        if (amt < 0.04f || r < 2f) return;
        float bobY = sin(t * 2.6f) * r * 0.18f;
        fill.setColor(0xFFE9DBFF);
        fill.setAlpha(clampA((int) (210 * amt)));
        cv.drawCircle(x - r * 1.15f, y + r * 1.05f + bobY * 0.4f, r * 0.22f, fill);
        cv.drawCircle(x - r * 0.68f, y + r * 0.62f + bobY * 0.7f, r * 0.34f, fill);

        // Đám mây nhỏ chứa 3 chấm nhảy
        fill.setColor(0xFF2D1E3B);
        fill.setAlpha(clampA((int) (230 * amt)));
        oval.set(x - r * 0.75f, y - r * 0.55f + bobY, x + r * 1.35f, y + r * 0.62f + bobY);
        cv.drawRoundRect(oval, r * 0.55f, r * 0.55f, fill);
        stroke.setColor(0xFFD7C6FF);
        stroke.setStrokeWidth(Math.max(1.2f * density, r * 0.09f));
        stroke.setAlpha(clampA((int) (200 * amt)));
        cv.drawRoundRect(oval, r * 0.55f, r * 0.55f, stroke);

        for (int i = 0; i < 3; i++) {
            float bounce = sin(t * 5.2f - i * 0.9f);
            float dotR = r * (0.14f + 0.05f * (0.5f + 0.5f * bounce));
            fill.setColor(i == 1 ? 0xFFF27CA7 : 0xFF7FE3C3);
            fill.setAlpha(clampA((int) (240 * amt)));
            cv.drawCircle(x - r * 0.18f + i * r * 0.48f,
                    y + r * 0.04f + bobY - Math.max(0f, bounce) * r * 0.14f, dotR, fill);
        }
    }

    /** Hiệu ứng chữ Zzz trôi nhẹ lên khi Ly Ly đang ngủ (STOPPED). */
    private void drawSleepZzz(Canvas cv, float x, float y, float r, float t) {
        if (wSleep < 0.05f) return;
        textPaint.setColor(0xFFCBB6D9);
        for (int i = 0; i < 3; i++) {
            float p = frac(t * 0.26f + i * 0.33f);
            float alpha = (float) Math.sin(p * Math.PI);
            textPaint.setAlpha(clampA((int) (210 * alpha * wSleep)));
            textPaint.setTextSize(r * (0.11f + 0.09f * p));
            float zx = x + p * r * 0.28f + sin(p * 4.5f + i) * r * 0.06f;
            float zy = y - p * r * 0.46f;
            cv.drawText(i == 2 ? "Z" : "z", zx, zy, textPaint);
        }
    }

    /** Vòng sóng pastel tỏa ra khi người dùng chạm vào khuôn mặt Ly Ly. */
    private void drawTouchRipple(Canvas cv, long nowMs, float r) {
        if (rippleAge >= 1f) return;
        rippleAge = (nowMs - rippleStartMs) / 650f;
        if (rippleAge >= 1f) return;
        float ease = 1f - (1f - rippleAge) * (1f - rippleAge);
        stroke.setColor(0xFFF9C6DA);
        stroke.setStrokeWidth(Math.max(1.5f * density, r * 0.022f * (1f - ease)));
        stroke.setAlpha(clampA((int) (185 * (1f - ease))));
        cv.drawCircle(rippleX, rippleY, r * (0.12f + 0.72f * ease), stroke);
    }

    private static float lerp(float cur, float target) {
        return cur + (target - cur) * 0.13f;
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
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
