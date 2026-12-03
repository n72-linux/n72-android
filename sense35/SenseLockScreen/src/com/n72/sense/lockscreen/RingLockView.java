package com.n72.sense.lockscreen;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * HTC Sense 3.5 Drag-Ring Lockscreen View.
 * - Drag the metallic ring upward into the unlock zone to unlock Home.
 * - Drag any of the 4 arc shortcuts (Music, Photos, Browser, Settings) down into the ring to launch directly.
 */
public final class RingLockView extends View {
    public interface Callback {
        void onUnlock(int shortcutIndex); // -1 = Home, 0..3 = shortcut
    }

    private static final String[] SHORTCUT_LABELS = { "Music", "Photos", "Browser", "Settings" };
    private static final int[] SHORTCUT_COLORS = { 0xFF7FD21A, 0xFFF2B638, 0xFF42B8F0, 0xFF8892A0 };

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        mRestRingX = w * 0.5f;
        mRestRingY = h - 38f * d;
        mRingX = mRestRingX;
        mRingY = mRestRingY;

        float[] xs = { w * 0.16f, w * 0.385f, w * 0.615f, w * 0.84f };
        float[] ys = { h - 134f * d, h - 150f * d, h - 150f * d, h - 134f * d };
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
            if (dist(x, y, mRestRingX, mRestRingY) <= 58f * d) {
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
                mRingY = Math.min(mRestRingY + 12f * d, y);
                mTargetArmed = (mRestRingY - mRingY) > 78f * d;
                invalidate();
            } else if (mDragMode == 2) {
                mDragSX = x;
                mDragSY = y;
                mTargetArmed = dist(x, y, mRestRingX, mRestRingY) < 62f * d;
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

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;

        // Classic Sense Bokeh lockscreen backdrop
        mPaint.setShader(new LinearGradient(0, 0, w, h,
            new int[] { 0xFF0A32A8, 0xFF108A68, 0xFF9EC024, 0xFFE88618, 0xFF2848B8 },
            new float[] { 0f, 0.28f, 0.55f, 0.78f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, mPaint);
        mPaint.setShader(null);

        mPaint.setShader(new RadialGradient(w * 0.72f, h * 0.28f, w * 0.45f,
            0x44FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawCircle(w * 0.72f, h * 0.28f, w * 0.45f, mPaint);
        mPaint.setShader(null);

        // Top mini Sense flip clock + date
        drawTopClock(canvas, w, d);

        // Unlock halo when dragging ring upward
        if (mDragMode == 1) {
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(2f * d);
            mPaint.setColor(mTargetArmed ? 0xFF98F020 : 0x66FFFFFF);
            canvas.drawCircle(mRestRingX, mRestRingY - 96f * d, 48f * d, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
        }

        // Bottom curved lock tray
        float trayY = h - 98f * d;
        Path tray = new Path();
        tray.moveTo(0, trayY + 26f * d);
        tray.quadTo(w * 0.5f, trayY - 22f * d, w, trayY + 26f * d);
        tray.lineTo(w, h);
        tray.lineTo(0, h);
        tray.close();

        mPaint.setShader(new LinearGradient(0, trayY, 0, h, 0xCC242932, 0xEE0B0E14, Shader.TileMode.CLAMP));
        canvas.drawPath(tray, mPaint);
        mPaint.setShader(null);

        // 4 Arc Shortcut Orbs
        for (int i = 0; i < 4; i++) {
            float sx = (mDragMode == 2 && mDragShortcut == i) ? mDragSX : mSlotX[i];
            float sy = (mDragMode == 2 && mDragShortcut == i) ? mDragSY : mSlotY[i];
            drawShortcutOrb(canvas, sx, sy, SHORTCUT_LABELS[i], SHORTCUT_COLORS[i], d);
        }

        // Hint label
        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(11f * d);
        mTextPaint.setColor(mTargetArmed ? 0xFFB8FF40 : 0xCCFFFFFF);
        String hint = (mDragMode == 2) ? "Drop shortcut into ring"
                    : (mTargetArmed ? "Release to unlock" : "Drag ring up to unlock");
        canvas.drawText(hint, w * 0.5f, h - 84f * d, mTextPaint);

        // Metallic 3D Sense Drag Ring
        drawMetallicRing(canvas, mRingX, mRingY, mTargetArmed, d);
    }

    private void drawTopClock(Canvas canvas, int w, float d) {
        Calendar cal = Calendar.getInstance();
        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hr = is24 ? cal.get(Calendar.HOUR_OF_DAY) : cal.get(Calendar.HOUR);
        if (!is24 && hr == 0) hr = 12;
        String hStr = String.valueOf(hr);
        String mStr = String.format(Locale.US, "%02d", cal.get(Calendar.MINUTE));
        String ampm = is24 ? "" : (cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        String date = new SimpleDateFormat("EEE, MMM d", Locale.US).format(cal.getTime());

        float pad = 22f * d;
        float gap = 10f * d;
        float cw = (w - 2f * pad - gap) * 0.5f;
        float ch = 88f * d;
        float top = 28f * d;

        drawMiniCard(canvas, pad, top, cw, ch, hStr, ampm, d);
        drawMiniCard(canvas, pad + cw + gap, top, cw, ch, mStr, "", d);

        mRect.set(pad, top + ch + 6f * d, w - pad, top + ch + 34f * d);
        mPaint.setColor(0xB810141A);
        canvas.drawRoundRect(mRect, 7f * d, 7f * d, mPaint);
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(12.5f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        canvas.drawText(date + "  \u00B7  15\u00B0 Cloudy", w * 0.5f, top + ch + 24f * d, mTextPaint);
    }

    private void drawMiniCard(Canvas canvas, float x, float y, float w, float h, String txt, String tag, float d) {
        mRect.set(x, y, x + w, y + h);
        mPaint.setShader(new LinearGradient(0, y, 0, y + h,
            new int[] { 0xFFFFFFFF, 0xFFF0F3F6, 0xFFD8DCE3, 0xFFC4C9D2 },
            new float[] { 0f, 0.49f, 0.51f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, 8f * d, 8f * d, mPaint);
        mPaint.setShader(null);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextSize(h * 0.74f);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setColor(0xFF14181E);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        canvas.drawText(txt, x + w * 0.5f, y + h * 0.5f - (fm.ascent + fm.descent) * 0.5f, mTextPaint);

        if (tag.length() > 0) {
            mTextPaint.setTextSize(10f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(tag, x + 6f * d, y + h - 7f * d, mTextPaint);
        }
        mPaint.setColor(0x88383E48);
        canvas.drawRect(x + 2f * d, y + h * 0.5f - 0.8f * d, x + w - 2f * d, y + h * 0.5f + 0.8f * d, mPaint);
    }

    private void drawShortcutOrb(Canvas canvas, float cx, float cy, String label, int col, float d) {
        float r = 20f * d;
        mPaint.setColor(0x66000000);
        canvas.drawCircle(cx, cy + 2f * d, r + 1f * d, mPaint);
        mPaint.setShader(new LinearGradient(0, cy - r, 0, cy + r, col, 0xFF1A2028, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.5f * d);
        mPaint.setColor(0xAAFFFFFF);
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(9.5f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        canvas.drawText(label, cx, cy + r + 12f * d, mTextPaint);
    }

    private void drawMetallicRing(Canvas canvas, float cx, float cy, boolean glowing, float d) {
        float outerR = 46f * d;
        float strokeW = 10f * d;

        if (glowing) {
            mPaint.setShader(new RadialGradient(cx, cy, outerR + 18f * d,
                0x998BD818, 0x008BD818, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, outerR + 18f * d, mPaint);
            mPaint.setShader(null);
        }

        // Inner semi-transparent well
        mPaint.setColor(0x44000000);
        canvas.drawCircle(cx, cy, outerR - strokeW * 0.5f, mPaint);

        // Thick metallic bezel
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(strokeW);
        mPaint.setShader(new LinearGradient(0, cy - outerR, 0, cy + outerR,
            glowing ? new int[] { 0xFFD4FF60, 0xFF7EC810, 0xFF427000 }
                    : new int[] { 0xFFF2F5F8, 0xFF8C96A2, 0xFF3E444C, 0xFFD8DEE6 },
            null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, outerR - strokeW * 0.5f, mPaint);
        mPaint.setShader(null);

        mPaint.setStrokeWidth(1.5f * d);
        mPaint.setColor(0xCCFFFFFF);
        canvas.drawCircle(cx, cy, outerR, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }
}
