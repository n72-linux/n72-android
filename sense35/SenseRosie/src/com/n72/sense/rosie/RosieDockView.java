package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Unified curved HTC Sense Rosie dock matched to media_1796242624235_b118a5d8.jpg + rosie_navbar:
 * - Sculpted brushed-chrome top arch framing 3 flush, curved dark-glass segments separated by recessed seams:
 *   Left wing (Apps: circled up-arrow ^), Center wide arch (Music + note), Right wing (Personalize: +).
 * - Pre-caches resting dock bitmap for fast ARMv6 software blits.
 */
public final class RosieDockView extends View {
    public interface Listener {
        void onAppsClicked();
        void onCenterClicked();
        void onPersonalizeClicked();
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Listener mListener;
    private int mPressedZone = -1; // 0=left, 1=center, 2=right

    private Bitmap mCachedRest;
    private int mCacheW, mCacheH;

    public RosieDockView(Context context) {
        super(context);
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int zone = hitTest(event.getX(), event.getY());
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mPressedZone = zone;
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (zone != mPressedZone) {
                mPressedZone = (zone >= 0) ? zone : -1;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP) {
            int hit = mPressedZone;
            mPressedZone = -1;
            invalidate();
            if (hit >= 0 && hit == zone && mListener != null) {
                if (hit == 0) mListener.onAppsClicked();
                else if (hit == 1) mListener.onCenterClicked();
                else mListener.onPersonalizeClicked();
            }
            return true;
        } else if (action == MotionEvent.ACTION_CANCEL) {
            mPressedZone = -1;
            invalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private int hitTest(float x, float y) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || y < 0 || y > h) return -1;
        if (x < w * 0.24f) return 0;
        if (x > w * 0.76f) return 2;
        return 1;
    }

    private static float archY(float x, float w, float sideY, float peakY) {
        float t = x / w;
        return (1f - t) * (1f - t) * sideY + 2f * (1f - t) * t * peakY + t * t * sideY;
    }

    private void ensureRestCache(int w, int h, float d) {
        if (mCachedRest != null && !mCachedRest.isRecycled() && mCacheW == w && mCacheH == h) return;
        if (mCachedRest != null) mCachedRest.recycle();
        mCacheW = w;
        mCacheH = h;

        mCachedRest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(mCachedRest);
        renderDock(c, w, h, d, -1);
    }

    private void renderDock(Canvas c, int w, int h, float d, int pressedZone) {
        float sideY = h * 0.34f;
        float peakCtrlY = -h * 0.18f; // apex around h * 0.08f
        float innerSideY = sideY + 7f * d;
        float innerPeakCtrlY = peakCtrlY + 7f * d;
        float sepL = w * 0.24f;
        float sepR = w * 0.76f;

        // 1) Outer brushed metallic arch bezel
        Path outerArch = new Path();
        outerArch.moveTo(0, sideY);
        outerArch.quadTo(w * 0.5f, peakCtrlY, w, sideY);
        outerArch.lineTo(w, h);
        outerArch.lineTo(0, h);
        outerArch.close();

        Path outerRim = new Path();
        outerRim.moveTo(0, sideY);
        outerRim.quadTo(w * 0.5f, peakCtrlY, w, sideY);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(5f * d);
        mPaint.setShader(null);
        mPaint.setColor(0x48000000);
        c.drawPath(outerRim, mPaint);

        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, 0, 0, h,
            new int[] { 0xFFD0D6DE, 0xFF7D8590, 0xFF282C34, 0xFF0E1116 },
            new float[] { 0f, 0.24f, 0.60f, 1f }, Shader.TileMode.CLAMP));
        c.drawPath(outerArch, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.3f * d));
        mPaint.setColor(0xD8F2F6FA);
        c.drawPath(outerRim, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // 2) Recessed curved dark-glass segmented tray flush inside chrome arch
        float padX = 6f * d;
        float botY = h - 4f * d;
        Path innerTray = new Path();
        innerTray.moveTo(padX, archY(padX, w, innerSideY, innerPeakCtrlY));
        innerTray.quadTo(w * 0.5f, innerPeakCtrlY, w - padX, archY(w - padX, w, innerSideY, innerPeakCtrlY));
        innerTray.lineTo(w - padX, botY);
        innerTray.lineTo(padX, botY);
        innerTray.close();

        c.save();
        c.clipPath(innerTray);

        // Dark-glass rest fill across whole inner tray
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, innerSideY - 6f * d, 0, botY,
            new int[] { 0xFF545B66, 0xFF2B3038, 0xFF14181E, 0xFF20252D },
            new float[] { 0f, 0.44f, 0.52f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(padX, 0, w - padX, botY, mPaint);
        mPaint.setShader(null);

        // Highlight active pressed zone with HTC Sense green (#FF7FB118)
        if (pressedZone >= 0) {
            float x0 = (pressedZone == 0) ? padX : (pressedZone == 1 ? sepL : sepR);
            float x1 = (pressedZone == 0) ? sepL : (pressedZone == 1 ? sepR : w - padX);
            mPaint.setColor(0xFFFFFFFF);
            mPaint.setShader(new LinearGradient(0, 0, 0, botY,
                0xFF9AE624, 0xFF5A9206, Shader.TileMode.CLAMP));
            c.drawRect(x0, 0, x1, botY, mPaint);
            mPaint.setShader(null);
        }

        // Etched vertical dividers between left | center | right flush segments
        mPaint.setColor(0xFF0A0C10);
        c.drawRect(sepL - 1f, 0, sepL + 0.8f * d, botY, mPaint);
        c.drawRect(sepR - 1f, 0, sepR + 0.8f * d, botY, mPaint);
        mPaint.setColor(0x44FFFFFF);
        c.drawRect(sepL + 0.8f * d, 0, sepL + 1.6f * d, botY, mPaint);
        c.drawRect(sepR + 0.8f * d, 0, sepR + 1.6f * d, botY, mPaint);

        c.restore();

        // Crisp inner bevel rim around recessed tray
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(0x88A8B2BE);
        c.drawPath(innerTray, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // 3) Glyphs matching EVO 4G photo:
        // Left: Circled up-chevron (All Apps)
        float lcx = (padX + sepL) * 0.5f;
        float lcy = (archY(lcx, w, innerSideY, innerPeakCtrlY) + botY) * 0.52f;
        float iconR = 9f * d;
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.6f * d);
        mPaint.setColor(0xFFF0F4F8);
        c.drawCircle(lcx, lcy, iconR, mPaint);
        Path upArr = new Path();
        upArr.moveTo(lcx - 4f * d, lcy + 1.5f * d);
        upArr.lineTo(lcx, lcy - 3f * d);
        upArr.lineTo(lcx + 4f * d, lcy + 1.5f * d);
        c.drawPath(upArr, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Center: Music note + "Music" cleanly inside wide arch
        float mcy = (archY(w * 0.5f, w, innerSideY, innerPeakCtrlY) + botY) * 0.52f;
        float noteX = w * 0.415f;
        mPaint.setColor(0xFFFFFFFF);
        c.drawCircle(noteX - 3.5f * d, mcy + 2.5f * d, 3.0f * d, mPaint);
        c.drawRect(noteX - 1.2f * d, mcy - 8.0f * d, noteX + 0.8f * d, mcy + 2.5f * d, mPaint);
        c.drawRect(noteX - 1.2f * d, mcy - 8.0f * d, noteX + 6.2f * d, mcy - 5.0f * d, mPaint);

        mTextPaint.setTypeface(Typeface.SANS_SERIF);
        mTextPaint.setTextSize(14f * d);
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float textY = mcy - (fm.ascent + fm.descent) * 0.5f;
        mTextPaint.setColor(0xCC000000);
        c.drawText("Music", w * 0.465f, textY - 1f, mTextPaint);
        mTextPaint.setColor(0xFFFFFFFF);
        c.drawText("Music", w * 0.465f, textY, mTextPaint);

        // Right: Classic Sense '+' Personalize icon
        float rcx = (sepR + (w - padX)) * 0.5f;
        float rcy = (archY(rcx, w, innerSideY, innerPeakCtrlY) + botY) * 0.52f;
        float arm = 6.5f * d;
        float th = 1.4f * d;
        mPaint.setColor(0xFFF0F4F8);
        c.drawRect(rcx - arm, rcy - th, rcx + arm, rcy + th, mPaint);
        c.drawRect(rcx - th, rcy - arm, rcx + th, rcy + arm, mPaint);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        if (mPressedZone < 0) {
            ensureRestCache(w, h, d);
            mPaint.setShader(null);
            mPaint.setColor(0xFFFFFFFF);
            canvas.drawBitmap(mCachedRest, 0f, 0f, mPaint);
        } else {
            renderDock(canvas, w, h, d, mPressedZone);
        }
    }
}
