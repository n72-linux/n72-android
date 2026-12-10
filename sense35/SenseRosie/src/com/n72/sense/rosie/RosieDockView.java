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

    private float mScrollProg = 0.5f;
    private boolean mScrollActive = false;
    private int mPageCount = 5;
    private final Path mTrackPath = new Path();
    private final float[] mThumbPts = new float[10 * 4];
    private final Runnable mFadeOutRun = new Runnable() {
        @Override public void run() {
            mScrollActive = false;
            invalidate();
        }
    };

    public RosieDockView(Context context) {
        super(context);
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    public void setScrollProgress(float norm0to1, boolean userScroll) {
        mScrollProg = Math.max(0f, Math.min(1f, norm0to1));
        if (userScroll) {
            mScrollActive = true;
            removeCallbacks(mFadeOutRun);
            postDelayed(mFadeOutRun, 900L);
        }
        invalidate();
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
        float sideY = h * 0.42f;
        float peakCtrlY = -h * 0.14f;
        float innerSideY = sideY + 6f * d;
        float innerPeakCtrlY = peakCtrlY + 6f * d;
        float sepL = w * 0.23f;
        float sepR = w * 0.77f;

        // 1) Outer sweeping brushed-chrome metallic arch bezel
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
        mPaint.setStrokeWidth(6f * d);
        mPaint.setShader(null);
        mPaint.setColor(0x52000000);
        c.drawPath(outerRim, mPaint);

        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, 0, 0, h,
            new int[] { 0xFFD8DEE6, 0xFF8A929E, 0xFF30353E, 0xFF101318 },
            new float[] { 0f, 0.22f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        c.drawPath(outerArch, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.4f * d));
        mPaint.setColor(0xE8F6F9FC);
        c.drawPath(outerRim, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // 2) Three sculpted dark-glass rounded capsules inset inside brushed-chrome dock arch
        float padX = 7f * d;
        float gapX = 3f * d;
        float botY = h - 4.5f * d;
        float cr = 5f * d;
        float[][] segs = {
            { padX, sepL - gapX },
            { sepL + gapX, sepR - gapX },
            { sepR + gapX, w - padX },
        };
        for (int i = 0; i < 3; i++) {
            float sx0 = segs[i][0];
            float sx1 = segs[i][1];
            float smid = (sx0 + sx1) * 0.5f;
            float yL = archY(sx0, w, innerSideY, innerPeakCtrlY);
            float yR = archY(sx1, w, innerSideY, innerPeakCtrlY);
            float yMid = archY(smid, w, innerSideY, innerPeakCtrlY) - (i == 1 ? 4f * d : 1f * d);

            Path segPath = new Path();
            segPath.moveTo(sx0, yL + cr);
            segPath.quadTo(sx0, yL, sx0 + cr, archY(sx0 + cr, w, innerSideY, innerPeakCtrlY));
            segPath.quadTo(smid, yMid, sx1 - cr, archY(sx1 - cr, w, innerSideY, innerPeakCtrlY));
            segPath.quadTo(sx1, yR, sx1, yR + cr);
            segPath.lineTo(sx1, botY - cr);
            segPath.quadTo(sx1, botY, sx1 - cr, botY);
            segPath.lineTo(sx0 + cr, botY);
            segPath.quadTo(sx0, botY, sx0, botY - cr);
            segPath.close();

            c.save();
            c.clipPath(segPath);
            mPaint.setColor(0xFFFFFFFF);
            if (pressedZone == i) {
                mPaint.setShader(new LinearGradient(0, 0, 0, botY,
                    new int[] { 0xFFA2EA28, 0xFF7FB118, 0xFF4D7706 },
                    new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
            } else {
                mPaint.setShader(new LinearGradient(0, innerSideY - 6f * d, 0, botY,
                    new int[] { 0xFF525A66, 0xFF22272F, 0xFF0D1015, 0xFF1A1F26 },
                    new float[] { 0f, 0.44f, 0.54f, 1f }, Shader.TileMode.CLAMP));
            }
            c.drawRect(sx0, 0, sx1, botY, mPaint);
            mPaint.setShader(null);
            c.restore();

            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(Math.max(1f, 1.1f * d));
            mPaint.setColor(pressedZone == i ? 0xFFD0F7A7 : 0x88A6B0BC);
            c.drawPath(segPath, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
        }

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

        // 4) Static subtle curved page-track groove baked into dock rest cache
        buildArchSegmentPath(mTrackPath, w, sideY, peakCtrlY, 3.5f * d, 0.12f, 0.88f, 16);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeWidth(3.0f * d);
        mPaint.setColor(0x2E000000);
        c.drawPath(mTrackPath, mPaint);
        mPaint.setStrokeWidth(1.5f * d);
        mPaint.setColor(0x28FFFFFF);
        c.drawPath(mTrackPath, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setStrokeCap(Paint.Cap.BUTT);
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

        drawCurvedPageIndicator(canvas, w, h, d);
    }

    private void drawCurvedPageIndicator(Canvas canvas, int w, int h, float d) {
        float sideY = h * 0.42f;
        float peakCtrlY = -h * 0.14f;
        float lift = 3.5f * d;

        float trackStart = 0.12f;
        float trackEnd = 0.88f;
        float span = (trackEnd - trackStart) / mPageCount;
        float startFrac = trackStart + mScrollProg * ((trackEnd - trackStart) - span);
        float endFrac = startFrac + span;

        int segs = 10;
        float prevX = startFrac * w;
        float prevY = archY(prevX, w, sideY, peakCtrlY) - lift;
        for (int i = 0; i < segs; i++) {
            float frac = startFrac + (endFrac - startFrac) * ((float) (i + 1) / segs);
            float nx = frac * w;
            float ny = archY(nx, w, sideY, peakCtrlY) - lift;
            int k = i * 4;
            mThumbPts[k]     = prevX;
            mThumbPts[k + 1] = prevY;
            mThumbPts[k + 2] = nx;
            mThumbPts[k + 3] = ny;
            prevX = nx;
            prevY = ny;
        }

        // Emitted via drawLines -> pure GPU batched quads in libn72hwui (0 CPU fallbacks)
        mPaint.setShader(null);
        mPaint.setMaskFilter(null);
        mPaint.setPathEffect(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(5.0f * d);
        mPaint.setColor(mScrollActive ? 0x889CE626 : 0x36FFFFFF);
        canvas.drawLines(mThumbPts, mPaint);

        mPaint.setStrokeWidth(2.6f * d);
        mPaint.setColor(mScrollActive ? 0xFFF4FFF0 : 0xC0FFFFFF);
        canvas.drawLines(mThumbPts, mPaint);

        mPaint.setStyle(Paint.Style.FILL);
    }

    private static void buildArchSegmentPath(Path out, int w, float sideY, float peakCtrlY,
                                             float lift, float f0, float f1, int steps) {
        out.reset();
        for (int i = 0; i <= steps; i++) {
            float frac = f0 + (f1 - f0) * ((float) i / steps);
            float x = frac * w;
            float y = archY(x, w, sideY, peakCtrlY) - lift;
            if (i == 0) out.moveTo(x, y);
            else out.lineTo(x, y);
        }
    }
}
