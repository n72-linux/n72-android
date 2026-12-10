package com.n72.sense.lockscreen;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * HTC Sense 3.5 Drag-Ring Lockscreen matched to Pico HVGA RE (`HtcLockScreen.apk`):
 * - Two-tone curved bottom navbar tray (`lockscreen_navbar`: 320x56dp)
 * - Conical SweepGradient brushed-chrome ring (`lockscreen_ring`: 160x161dp visual)
 * - 110dp upward unlock gap, 52dp shortcut drop radius, RingMoveRate ring attraction,
 *   and HTC Sense green (#FF7FB118) armed glow + expanding ripple waves.
 */
public final class RingLockView extends View {
    public interface Callback {
        void onUnlock(int shortcutIndex); // -1 = Home, 0..3 = shortcut
    }

    private static final String[] SHORTCUT_LABELS = { "Music", "Photos", "Browser", "Settings" };
    private static final int[] SHORTCUT_COLORS = { 0xFF7FB118, 0xFFF2B638, 0xFF42B8F0, 0xFF7B8592 };

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Handler mHandler = new Handler();
    private final Callback mCallback;

    private float mRingX, mRingY;
    private float mRestRingX, mRestRingY;
    private final float[] mSlotX = new float[4];
    private final float[] mSlotY = new float[4];

    private int mDragMode = 0; // 0=none, 1=ring, 2=shortcut
    private int mDragShortcut = -1;
    private float mDragSX, mDragSY;
    private boolean mTargetArmed = false;

    private Bitmap mBgBitmap;
    private Bitmap mRingRestBmp;
    private Bitmap mRingArmedBmp;
    private int mBgW = 0, mBgH = 0, mRingBmpPx = 0;

    private Bitmap mTopClockBmp;
    private int mTopClockW = 0;
    private String mTopClockKey = null;
    private final Bitmap[] mOrbBmps = new Bitmap[4];
    private float mOrbDensity = 0f;

    private final Runnable mClockTick = new Runnable() {
        @Override public void run() {
            invalidate();
            mHandler.postDelayed(this, 1000L);
        }
    };

    private final Runnable mSpringStep = new Runnable() {
        @Override public void run() {
            boolean moving = false;
            if (mDragMode == 0) {
                float dx = mRestRingX - mRingX;
                float dy = mRestRingY - mRingY;
                if (Math.abs(dx) > 0.8f || Math.abs(dy) > 0.8f) {
                    mRingX += dx * 0.28f;
                    mRingY += dy * 0.28f;
                    moving = true;
                } else {
                    mRingX = mRestRingX;
                    mRingY = mRestRingY;
                }
            }
            invalidate();
            if (moving) mHandler.postDelayed(this, 16L);
        }
    };

    public RingLockView(Context context, Callback cb) {
        super(context);
        mCallback = cb;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mHandler.postDelayed(mClockTick, 1000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mHandler.removeCallbacks(mClockTick);
        mHandler.removeCallbacks(mSpringStep);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float d = getResources().getDisplayMetrics().density;
        // Ring rests near bottom tray lip (lockscreen_navbar=56dp -> h - 56dp, ring center ~ h - 32dp)
        mRestRingX = w * 0.5f;
        mRestRingY = h - 32f * d;
        mRingX = mRestRingX;
        mRingY = mRestRingY;

        // 4 curved arc shortcuts cleanly clear of "Drag ring up to unlock" hint
        float[] xs = { w * 0.14f, w * 0.375f, w * 0.625f, w * 0.86f };
        float[] ys = { h - 150f * d, h - 176f * d, h - 176f * d, h - 150f * d };
        for (int i = 0; i < 4; i++) {
            mSlotX[i] = xs[i];
            mSlotY[i] = ys[i];
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float d = getResources().getDisplayMetrics().density;
        float x = ev.getX();
        float y = ev.getY();
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            mHandler.removeCallbacks(mSpringStep);
            if (dist(x, y, mRestRingX, mRestRingY) <= 68f * d) {
                mDragMode = 1;
                mTargetArmed = false;
                mRingX = x;
                mRingY = y;
                invalidate();
                return true;
            }
            for (int i = 0; i < 4; i++) {
                if (dist(x, y, mSlotX[i], mSlotY[i]) <= 34f * d) {
                    mDragMode = 2;
                    mDragShortcut = i;
                    mDragSX = x;
                    mDragSY = y;
                    mTargetArmed = false;
                    invalidate();
                    return true;
                }
            }
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (mDragMode == 1) {
                mRingX = x;
                mRingY = Math.min(mRestRingY + 10f * d, y);
                // Match HtcLockScreen RE lockscreen_unlock_up_gap = 110px
                mTargetArmed = (mRestRingY - mRingY) >= 100f * d;
                invalidate();
            } else if (mDragMode == 2) {
                mDragSX = x;
                mDragSY = y;
                // Subtle RingMoveRate attraction toward dragged shortcut
                float pull = Math.max(0f, Math.min(1f, (y - mSlotY[mDragShortcut]) / Math.max(1f, (mRestRingY - mSlotY[mDragShortcut]))));
                mRingX = mRestRingX + (x - mRestRingX) * (0.28f * pull);
                mRingY = mRestRingY - 18f * d * pull;
                // Match HtcLockScreen RE lockscreen_unlockring_radius = 52px
                mTargetArmed = dist(x, y, mRestRingX, mRestRingY) < 58f * d;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean armed = mTargetArmed;
            int mode = mDragMode;
            int sc = mDragShortcut;
            mDragMode = 0;
            mDragShortcut = -1;
            mTargetArmed = false;

            if (armed && mCallback != null) {
                mCallback.onUnlock(mode == 2 ? sc : -1);
                return true;
            }
            mHandler.post(mSpringStep);
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void ensureBackdrop(int w, int h, float d) {
        if (mBgBitmap != null && !mBgBitmap.isRecycled() && mBgW == w && mBgH == h) return;
        if (mBgBitmap != null) mBgBitmap.recycle();
        mBgW = w;
        mBgH = h;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, 0, w, h * 0.78f,
            new int[] { 0xFF061E98, 0xFF0E42D8, 0xFF148C78, 0xFFE68C14, 0xFFD45210 },
            new float[] { 0f, 0.34f, 0.56f, 0.82f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        p.setShader(new RadialGradient(w * 0.14f, h * 0.80f, w * 0.58f,
            0xA0082498, 0x00082498, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.80f, h * 0.24f, w * 0.45f,
            0x9080E020, 0x0080E020, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.86f, h * 0.78f, w * 0.46f,
            0xB0F07010, 0x00F07010, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.56f, h * 0.74f, Math.min(w, h) * 0.38f,
            0x88E03C78, 0x00E03C78, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        float minDim = Math.min(w, h);
        float[][] discs = {
            { 0.16f, 0.24f, 0.22f, 0x3860A8FF },
            { 0.72f, 0.28f, 0.22f, 0x40FFC860 },
            { 0.34f, 0.54f, 0.18f, 0x3460E8C8 },
            { 0.64f, 0.60f, 0.17f, 0x3CFFA870 },
            { 0.46f, 0.74f, 0.14f, 0x34FF78D0 },
        };
        for (int i = 0; i < discs.length; i++) {
            float[] db = discs[i];
            int col = (int) db[3];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(db[0] * w, db[1] * h, db[2] * minDim,
                new int[] { col, col, col & 0x00FFFFFF },
                new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(db[0] * w, db[1] * h, db[2] * minDim, p);
        }
        float[][] rings = {
            { 0.20f, 0.26f, 0.15f, 0x3688CCFF },
            { 0.70f, 0.32f, 0.16f, 0x36FFC460 },
            { 0.36f, 0.62f, 0.14f, 0x3280F098 },
        };
        for (int i = 0; i < rings.length; i++) {
            float[] rb = rings[i];
            int col = (int) rb[3];
            int faint = (col & 0x00FFFFFF) | 0x10000000;
            p.setShader(new RadialGradient(rb[0] * w, rb[1] * h, rb[2] * minDim,
                new int[] { faint, faint, col, col & 0x00FFFFFF },
                new float[] { 0f, 0.80f, 0.93f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(rb[0] * w, rb[1] * h, rb[2] * minDim, p);
        }
        p.setShader(null);

        // Two-tone curved bottom navbar matching lockscreen_navbar.png (320x56dp)
        float navTop = h - 56f * d;
        Path arch = new Path();
        arch.moveTo(0, navTop + 14f * d);
        arch.quadTo(w * 0.5f, navTop - 16f * d, w, navTop + 14f * d);
        arch.lineTo(w, h);
        arch.lineTo(0, h);
        arch.close();

        Path lower = new Path();
        lower.moveTo(0, navTop + 32f * d);
        lower.quadTo(w * 0.5f, navTop + 8f * d, w, navTop + 32f * d);
        lower.lineTo(w, h);
        lower.lineTo(0, h);
        lower.close();

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, navTop, 0, navTop + 36f * d,
            0xB38D8D8D, 0xB35A5A5A, Shader.TileMode.CLAMP));
        c.drawPath(arch, p);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, navTop + 24f * d, 0, h,
            0xC81F1F1F, 0xD8101010, Shader.TileMode.CLAMP));
        c.drawPath(lower, p);
        p.setShader(null);

        Path rim = new Path();
        rim.moveTo(0, navTop + 14f * d);
        rim.quadTo(w * 0.5f, navTop - 16f * d, w, navTop + 14f * d);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 1.5f * d));
        p.setColor(0x99F0F4F8);
        c.drawPath(rim, p);

        mBgBitmap = bmp;
    }

    private Bitmap ensureRingBitmap(float d, boolean armed) {
        // Match lockscreen_ring.png: ~148dp outer visual bezel (~160px asset w/ glow margin)
        int px = Math.round(176f * d);
        if (armed && mRingArmedBmp != null && !mRingArmedBmp.isRecycled() && mRingBmpPx == px) return mRingArmedBmp;
        if (!armed && mRingRestBmp != null && !mRingRestBmp.isRecycled() && mRingBmpPx == px) return mRingRestBmp;

        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = px * 0.5f, cy = px * 0.5f;
        float outerR = 64f * d;
        float strokeW = 14f * d;
        float midR = outerR - strokeW * 0.5f;

        if (armed) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(cx, cy, outerR + 20f * d,
                0xB07FB118, 0x007FB118, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, outerR + 20f * d, p);
            p.setShader(null);
        }

        // Translucent dark well inside ring
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x40000000);
        c.drawCircle(cx, cy, outerR - strokeW, p);

        // Conical brushed-chrome SweepGradient bezel matching lockscreen_ring.png reflections
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(strokeW);
        p.setColor(0xFFFFFFFF);
        int[] cols = armed
            ? new int[] { 0xFFD0F7A7, 0xFF7FB118, 0xFF426804, 0xFFC2F068, 0xFF7FB118, 0xFF3E6402, 0xFFD0F7A7 }
            : new int[] { 0xFFF4F6F8, 0xFFA0A8B2, 0xFF424850, 0xFFEAEFF4, 0xFF9098A2, 0xFF383E46, 0xFFF4F6F8 };
        p.setShader(new SweepGradient(cx, cy, cols, new float[] { 0f, 0.16f, 0.34f, 0.52f, 0.68f, 0.85f, 1f }));
        c.drawCircle(cx, cy, midR, p);
        p.setShader(null);

        // Inner dark groove & specular edge
        p.setStrokeWidth(Math.max(2f, 3.5f * d));
        p.setColor(0xFF343840);
        c.drawCircle(cx, cy, outerR - strokeW + 1f * d, p);

        p.setStrokeWidth(Math.max(1f, 1.4f * d));
        p.setColor(armed ? 0xFFE4FFAA : 0xCCFFFFFF);
        c.drawCircle(cx, cy, outerR, p);
        c.drawCircle(cx, cy, outerR - strokeW - 1f * d, p);

        mRingBmpPx = px;
        if (armed) mRingArmedBmp = bmp;
        else mRingRestBmp = bmp;
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        ensureBackdrop(w, h, d);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mBgBitmap, 0f, 0f, mPaint);

        // Top mini Sense flip clock + date (cached per minute -> 1 GPU quad)
        Bitmap tc = ensureTopClockBitmap(w, d);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(tc, 0f, 0f, mPaint);

        // Expanding unlock waves when dragging ring upward
        if (mDragMode == 1) {
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(2f * d);
            mPaint.setColor(mTargetArmed ? 0xFF9CE626 : 0x55FFFFFF);
            canvas.drawCircle(mRestRingX, mRestRingY - 100f * d, 52f * d, mPaint);
            if (mTargetArmed) {
                mPaint.setColor(0x667FB118);
                canvas.drawCircle(mRestRingX, mRestRingY - 100f * d, 68f * d, mPaint);
            }
            mPaint.setStyle(Paint.Style.FILL);
        }

        // 4 Arc Shortcut Orbs (pre-cached bitmaps -> 4 GPU quads)
        ensureOrbBitmaps(d);
        float orbCx = Math.round(66f * d) * 0.5f;
        float orbCy = 25f * d;
        for (int i = 0; i < 4; i++) {
            float sx = (mDragMode == 2 && mDragShortcut == i) ? mDragSX : mSlotX[i];
            float sy = (mDragMode == 2 && mDragShortcut == i) ? mDragSY : mSlotY[i];
            canvas.drawBitmap(mOrbBmps[i], sx - orbCx, sy - orbCy, mPaint);
        }

        // Hint label cleanly above the top rim of the resting ring
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(11.5f * d);
        mTextPaint.setColor(mTargetArmed ? 0xFFD0F7A7 : 0xEEFFFFFF);
        String hint = (mDragMode == 2) ? "Drop icon into ring"
                    : (mTargetArmed ? "Release to unlock" : "Drag ring up to unlock");
        canvas.drawText(hint, w * 0.5f, h - 108f * d, mTextPaint);

        // Metallic Conical 3D Sense Drag Ring
        Bitmap ringBmp = ensureRingBitmap(d, mTargetArmed);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(ringBmp, mRingX - ringBmp.getWidth() * 0.5f, mRingY - ringBmp.getHeight() * 0.5f, mPaint);
    }

    private Bitmap ensureTopClockBitmap(int w, float d) {
        Calendar cal = Calendar.getInstance();
        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hr = is24 ? cal.get(Calendar.HOUR_OF_DAY) : cal.get(Calendar.HOUR);
        if (!is24 && hr == 0) hr = 12;
        String hStr = String.valueOf(hr);
        String mStr = String.format(Locale.US, "%02d", cal.get(Calendar.MINUTE));
        String ampm = is24 ? "" : (cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        String date = new SimpleDateFormat("EEE, MMM d", Locale.US).format(cal.getTime());
        String key = hStr + ":" + mStr + ":" + ampm + ":" + date;

        int h = Math.round(168f * d);
        if (mTopClockBmp != null && !mTopClockBmp.isRecycled() && mTopClockW == w && key.equals(mTopClockKey)) {
            return mTopClockBmp;
        }
        if (mTopClockBmp == null || mTopClockBmp.isRecycled() || mTopClockW != w) {
            if (mTopClockBmp != null) mTopClockBmp.recycle();
            mTopClockBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mTopClockW = w;
        } else {
            mTopClockBmp.eraseColor(0);
        }
        drawTopClock(new Canvas(mTopClockBmp), w, d, hStr, mStr, ampm, date);
        mTopClockKey = key;
        return mTopClockBmp;
    }

    private void ensureOrbBitmaps(float d) {
        if (mOrbDensity == d && mOrbBmps[0] != null && !mOrbBmps[0].isRecycled()) return;
        int ow = Math.round(66f * d);
        int oh = Math.round(66f * d);
        for (int i = 0; i < 4; i++) {
            if (mOrbBmps[i] != null) mOrbBmps[i].recycle();
            mOrbBmps[i] = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(mOrbBmps[i]);
            drawShortcutOrb(c, ow * 0.5f, 25f * d, i, SHORTCUT_LABELS[i], SHORTCUT_COLORS[i], d);
        }
        mOrbDensity = d;
    }

    private void drawTopClock(Canvas canvas, int w, float d,
                              String hStr, String mStr, String ampm, String date) {

        float pad = 16f * d;
        float gap = 10f * d;
        float cw = (w - 2f * pad - gap) * 0.5f;
        float ch = 96f * d;
        float top = 26f * d;

        // Smoked-glass header strip behind carrier label and date bar
        mRect.set(10f * d, top + 12f * d, w - 10f * d, top + ch + 38f * d);
        mPaint.setShader(new LinearGradient(0, mRect.top, 0, mRect.bottom,
            new int[] { 0x805A606A, 0xA8181C22, 0xC80C0F14 },
            new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, 9f * d, 9f * d, mPaint);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(0x48FFFFFF);
        canvas.drawRoundRect(mRect, 9f * d, 9f * d, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(11f * d);
        mTextPaint.setColor(0xFFE6ECF4);
        mTextPaint.setShadowLayer(1.2f * d, 0f, 1f * d, 0xDD000000);
        canvas.drawText("iPod touch", w * 0.5f, 16f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);

        drawMiniCard(canvas, pad, top, cw, ch, hStr, ampm, d);
        drawMiniCard(canvas, pad + cw + gap, top, cw, ch, mStr, "", d);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(12f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShadowLayer(1.2f * d, 0f, 1f * d, 0xDD000000);
        canvas.drawText(date + "  \u00B7  15\u00B0 Mostly Cloudy", w * 0.5f, top + ch + 25f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void drawMiniCard(Canvas canvas, float x, float y, float w, float h, String txt, String tag, float d) {
        mRect.set(x, y, x + w, y + h);
        mPaint.setShader(null);
        mPaint.setColor(0x50000000);
        canvas.drawRoundRect(new RectF(x + 1f * d, y + 3f * d, x + w + 1f * d, y + h + 3.5f * d), 8f * d, 8f * d, mPaint);
        mPaint.setColor(0xFFB4BAC2);
        canvas.drawRoundRect(new RectF(x, y + 2f * d, x + w, y + h + 2f * d), 8f * d, 8f * d, mPaint);

        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, y, 0, y + h,
            new int[] { 0xFFFCFCFC, 0xFFE6EAEE, 0xFFFFFFFF, 0xFFD4D8DF },
            new float[] { 0f, 0.49f, 0.51f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, 8f * d, 8f * d, mPaint);
        mPaint.setShader(null);

        mTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        mTextPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        mTextPaint.setStrokeWidth(1.3f * d);
        mTextPaint.setTextScaleX(0.86f);
        mTextPaint.setTextSize(h * 0.80f);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setColor(0xFF14181E);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        canvas.drawText(txt, x + w * 0.5f, y + h * 0.5f - (fm.ascent + fm.descent) * 0.5f, mTextPaint);
        mTextPaint.setStyle(Paint.Style.FILL);
        mTextPaint.setTextScaleX(1f);

        if (tag.length() > 0) {
            mTextPaint.setTextSize(9.5f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(tag, x + 6f * d, y + h - 7f * d, mTextPaint);
        }
        mPaint.setColor(0x99383E46);
        canvas.drawRect(x + 1f, y + h * 0.5f - 0.5f * d, x + w - 1f, y + h * 0.5f + 0.3f * d, mPaint);
        mPaint.setColor(0xCCFFFFFF);
        canvas.drawRect(x + 1f, y + h * 0.5f + 0.3f * d, x + w - 1f, y + h * 0.5f + 0.9f * d, mPaint);
    }

    private void drawShortcutOrb(Canvas canvas, float cx, float cy, int idx, String label, int col, float d) {
        float r = 21f * d;
        mPaint.setShader(null);
        mPaint.setColor(0x70000000);
        canvas.drawCircle(cx, cy + 2.5f * d, r + 2f * d, mPaint);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, cy - r, 0, cy + r, col, 0xFF12161D, Shader.TileMode.CLAMP));
        cCircleWithGloss(canvas, cx, cy, r, d);

        // Crisp white shortcut glyph inside orb
        mPaint.setColor(0xFFF6F8FA);
        if (idx == 0) {
            // Music note
            canvas.drawCircle(cx - 4f * d, cy + 4f * d, 3.2f * d, mPaint);
            canvas.drawCircle(cx + 4f * d, cy + 2.5f * d, 3.2f * d, mPaint);
            canvas.drawRect(cx - 2f * d, cy - 7f * d, cx - 0.5f * d, cy + 4f * d, mPaint);
            canvas.drawRect(cx + 6f * d, cy - 8.5f * d, cx + 7.5f * d, cy + 2.5f * d, mPaint);
            canvas.drawRect(cx - 2f * d, cy - 8.5f * d, cx + 7.5f * d, cy - 6f * d, mPaint);
        } else if (idx == 1) {
            // Photos frame
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(1.6f * d);
            canvas.drawRoundRect(new RectF(cx - 8.5f * d, cy - 6.5f * d, cx + 8.5f * d, cy + 6.5f * d),
                1.5f * d, 1.5f * d, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
            Path mtn = new Path();
            mtn.moveTo(cx - 6.5f * d, cy + 4.5f * d);
            mtn.lineTo(cx - 1.5f * d, cy - 2f * d);
            mtn.lineTo(cx + 2.5f * d, cy + 2f * d);
            mtn.lineTo(cx + 5f * d, cy - 0.5f * d);
            mtn.lineTo(cx + 7f * d, cy + 4.5f * d);
            mtn.close();
            canvas.drawPath(mtn, mPaint);
        } else if (idx == 2) {
            // Browser globe
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(1.5f * d);
            canvas.drawCircle(cx, cy, 8.5f * d, mPaint);
            canvas.drawOval(new RectF(cx - 4f * d, cy - 8.5f * d, cx + 4f * d, cy + 8.5f * d), mPaint);
            canvas.drawLine(cx - 8.5f * d, cy, cx + 8.5f * d, cy, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
        } else {
            // Settings gear
            canvas.drawCircle(cx, cy, 5.5f * d, mPaint);
            for (int t = 0; t < 8; t++) {
                double a = (Math.PI * 2.0 * t) / 8.0;
                canvas.drawCircle(cx + (float) Math.cos(a) * 6.8f * d,
                                  cy + (float) Math.sin(a) * 6.8f * d, 2.0f * d, mPaint);
            }
            mPaint.setColor(0xFF282E36);
            canvas.drawCircle(cx, cy, 2.8f * d, mPaint);
        }

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(10f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShadowLayer(1.2f * d, 0f, 1f * d, 0xDD000000);
        canvas.drawText(label, cx, cy + r + 13f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void cCircleWithGloss(Canvas canvas, float cx, float cy, float r, float d) {
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setShader(null);
        canvas.save();
        Path orbClip = new Path();
        orbClip.addCircle(cx, cy, r - 1f, Path.Direction.CW);
        canvas.clipPath(orbClip);
        mPaint.setShader(new LinearGradient(0, cy - r, 0, cy, 0x60FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(cx - r, cy - r, cx + r, cy, mPaint);
        mPaint.setShader(null);
        canvas.restore();
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.4f * d);
        mPaint.setColor(0xD8FFFFFF);
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }
}
