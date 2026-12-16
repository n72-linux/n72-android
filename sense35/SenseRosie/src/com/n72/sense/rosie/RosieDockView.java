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
import android.view.ViewConfiguration;

/**
 * Clean-room HTC Sense 3.5 (Pico HVGA) Rosie button bar, measured from the stock
 * launcher_21 / button_bar layouts and Scrollbar curve integers:
 * - Two 147x56 smoked-glass buttons (left x=13, right x=160) with a ~21px rounded
 *   outer-top corner, 1px #B3B3B3 rim, #7D7D7D->#262626 upper gloss, hard step to a
 *   near-black translucent lower body; HTC lime two-step gradient when pressed.
 * - 25x25 white glyph over an 11sp white label (shadow 1,1,1) in each button:
 *   "All apps" (4x4 dot grid) and, on the Wi-Fi-only iPod, "Music" in place of "Phone".
 * - 26x3 page thumb riding the parabola through (0,25) (160,6) (320,25), rotated to the
 *   tangent, sliding across (320 - 26) px of travel.
 * Rest and pressed states are pre-rendered once per size so onDraw only blits bitmaps
 * and emits one drawLines batch for the thumb (allocation-free).
 */
public final class RosieDockView extends View {
    public interface Listener {
        void onAppsClicked();
        void onCenterClicked();
        void onPersonalizeClicked();
    }

    private static final float BTN_W = 147f;
    private static final float BTN_TOP = 6f;
    private static final float BTN_CORNER = 21f;
    private static final float LEFT_X = 13f;
    private static final float THUMB_W = 26f;
    private static final int THUMB_SEGS = 4;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private Listener mListener;
    private int mPressedZone = -1; // 0=left (All apps), 1=right (Music)

    private Bitmap mCachedRest;
    private final Bitmap[] mCachedPressed = new Bitmap[2];
    private int mCacheW, mCacheH;

    private float mScrollProg = 0.5f;
    private boolean mScrollActive = false;
    private final float[] mThumbPts = new float[THUMB_SEGS * 4];
    private boolean mLongPressFired = false;
    private final Runnable mLongPressRun = new Runnable() {
        @Override public void run() {
            // Sense: long-press the bar to open Personalize (iPod has no Menu key)
            mLongPressFired = true;
            mPressedZone = -1;
            invalidate();
            if (mListener != null) mListener.onPersonalizeClicked();
        }
    };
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
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(mFadeOutRun);
        removeCallbacks(mLongPressRun);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int zone = hitTest(event.getX(), event.getY());
        int action = event.getAction() & MotionEvent.ACTION_MASK;
        if (action == MotionEvent.ACTION_DOWN) {
            mPressedZone = zone;
            mLongPressFired = false;
            removeCallbacks(mLongPressRun);
            postDelayed(mLongPressRun, ViewConfiguration.getLongPressTimeout());
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (zone != mPressedZone && mPressedZone >= 0) {
                mPressedZone = -1;
                removeCallbacks(mLongPressRun);
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP) {
            removeCallbacks(mLongPressRun);
            if (mLongPressFired) {
                mLongPressFired = false;
                return true;
            }
            int hit = mPressedZone;
            mPressedZone = -1;
            invalidate();
            if (hit >= 0 && hit == zone && mListener != null) {
                if (hit == 0) mListener.onAppsClicked();
                else mListener.onCenterClicked();
            }
            return true;
        } else if (action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(mLongPressRun);
            mLongPressFired = false;
            mPressedZone = -1;
            invalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }

    private int hitTest(float x, float y) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || y < 0 || y > h || x < 0 || x > w) return -1;
        return (x < w * 0.5f) ? 0 : 1;
    }

    /** Stock Scrollbar curve: y = a(x - 160)^2 + 6 through (0,25) (160,6) (320,25), in dp. */
    private static float curveY(float xDp) {
        float t = xDp - 160f;
        return 6f + (19f / (160f * 160f)) * t * t;
    }

    private float sx(float dpX, int w) {
        return dpX * (w / 320f);
    }

    private void ensureCaches(int w, int h, float d) {
        if (mCachedRest != null && !mCachedRest.isRecycled() && mCacheW == w && mCacheH == h) return;
        recycleCaches();
        mCacheW = w;
        mCacheH = h;
        mCachedRest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(mCachedRest);
        renderButton(c, 0, w, h, d, false, 0f);
        renderButton(c, 1, w, h, d, false, 0f);
        renderTrack(c, w, d);

        int bw = Math.round(sx(BTN_W, w)) + 2;
        for (int i = 0; i < 2; i++) {
            mCachedPressed[i] = Bitmap.createBitmap(bw, h, Bitmap.Config.ARGB_8888);
            Canvas pc = new Canvas(mCachedPressed[i]);
            renderButton(pc, i, w, h, d, true, buttonLeft(i, w));
        }
    }

    private void recycleCaches() {
        if (mCachedRest != null) mCachedRest.recycle();
        mCachedRest = null;
        for (int i = 0; i < 2; i++) {
            if (mCachedPressed[i] != null) mCachedPressed[i].recycle();
            mCachedPressed[i] = null;
        }
    }

    private float buttonLeft(int idx, int w) {
        return idx == 0 ? sx(LEFT_X, w) : sx(LEFT_X + BTN_W, w);
    }

    /** Renders one button. originX shifts drawing so a pressed bitmap starts at its button's left edge. */
    private void renderButton(Canvas c, int idx, int w, int h, float d, boolean pressed, float originX) {
        float x0 = buttonLeft(idx, w) - originX;
        float x1 = x0 + sx(BTN_W, w);
        float top = BTN_TOP * d;
        float bot = h;
        float r = BTN_CORNER * d;
        float stepY = top + 25f * d; // hard gloss step (stock y=31 of 56)

        Path p = new Path();
        if (idx == 0) {
            p.moveTo(x0, bot);
            p.lineTo(x0, top + r);
            p.quadTo(x0, top, x0 + r, top);
            p.lineTo(x1, top);
            p.lineTo(x1, bot);
        } else {
            p.moveTo(x0, bot);
            p.lineTo(x0, top);
            p.lineTo(x1 - r, top);
            p.quadTo(x1, top, x1, top + r);
            p.lineTo(x1, bot);
        }
        p.close();

        c.save();
        c.clipPath(p);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);
        if (pressed) {
            mPaint.setShader(new LinearGradient(0, top, 0, stepY,
                0xFFBBED44, 0xFFA7CF51, Shader.TileMode.CLAMP));
            c.drawRect(x0, top, x1, stepY, mPaint);
            mPaint.setShader(new LinearGradient(0, stepY, 0, bot,
                0xFF8CBE1B, 0xFF669216, Shader.TileMode.CLAMP));
            c.drawRect(x0, stepY, x1, bot, mPaint);
            mPaint.setShader(null);
            mPaint.setColor(0xFFD2F385);
            c.drawRect(x0, top, x1, top + Math.max(1f, d), mPaint);
        } else {
            mPaint.setShader(new LinearGradient(0, top, 0, stepY,
                0xC87D7D7D, 0xAF262626, Shader.TileMode.CLAMP));
            c.drawRect(x0, top, x1, stepY, mPaint);
            mPaint.setShader(new LinearGradient(0, stepY, 0, bot,
                0xA6000000, 0xAA0E0E0E, Shader.TileMode.CLAMP));
            c.drawRect(x0, stepY, x1, bot, mPaint);
            // Inner-seam darkening (stock glass deepens toward the centre divider)
            float seamW = sx(40f, w);
            if (idx == 0) {
                mPaint.setShader(new LinearGradient(x1 - seamW, 0, x1, 0,
                    0x00000000, 0x30000000, Shader.TileMode.CLAMP));
                c.drawRect(x1 - seamW, top, x1, bot, mPaint);
            } else {
                mPaint.setShader(new LinearGradient(x0, 0, x0 + seamW, 0,
                    0x30000000, 0x00000000, Shader.TileMode.CLAMP));
                c.drawRect(x0, top, x0 + seamW, bot, mPaint);
            }
            mPaint.setShader(null);
            mPaint.setColor(0xDCB3B3B3);
            c.drawRect(x0, top, x1, top + Math.max(1f, d), mPaint);
        }
        mPaint.setShader(null);
        c.restore();

        // 1px dark outline (stock #80000000) and centre seam
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, d));
        mPaint.setColor(0x80000000);
        c.drawPath(p, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Glyph (25x25) above 11sp label, bottom-aligned with 4px padding
        float cx = (x0 + x1) * 0.5f;
        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextSize(11f * d);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float baseline = bot - 4f * d - fm.descent;
        float iconBottom = baseline + fm.ascent - 1f * d;
        float iconTop = iconBottom - 25f * d;
        if (idx == 0) drawAllAppsGlyph(c, cx, iconTop, d);
        else drawMusicGlyph(c, cx, iconTop, d);

        String label = idx == 0 ? "All apps" : "Music";
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShadowLayer(1f, 1f * d, 1f * d, 0xFF000000);
        c.drawText(label, cx, baseline, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    /** 4x4 grid of rounded white squares (home_icon_all_apps). */
    private void drawAllAppsGlyph(Canvas c, float cx, float top, float d) {
        float cell = 4f * d;
        float gap = 2.2f * d;
        float total = 4f * cell + 3f * gap;
        float left = cx - total * 0.5f;
        float t0 = top + (25f * d - total) * 0.5f;
        mPaint.setShader(null);
        for (int pass = 0; pass < 2; pass++) {
            mPaint.setColor(pass == 0 ? 0x99000000 : 0xFFFFFFFF);
            float off = pass == 0 ? 1f * d : 0f;
            for (int r = 0; r < 4; r++) {
                for (int col = 0; col < 4; col++) {
                    float l = left + col * (cell + gap) + off;
                    float tt = t0 + r * (cell + gap) + off;
                    mRect.set(l, tt, l + cell, tt + cell);
                    c.drawRoundRect(mRect, 0.8f * d, 0.8f * d, mPaint);
                }
            }
        }
    }

    /** Beamed eighth-note pair (Music replaces Phone on the Wi-Fi-only iPod). */
    private void drawMusicGlyph(Canvas c, float cx, float top, float d) {
        mPaint.setShader(null);
        for (int pass = 0; pass < 2; pass++) {
            float off = pass == 0 ? 1f * d : 0f;
            mPaint.setColor(pass == 0 ? 0x99000000 : 0xFFFFFFFF);
            float lx = cx - 5.5f * d + off;
            float rx = cx + 6.5f * d + off;
            float t = top + 3f * d + off;
            // stems
            c.drawRect(lx + 2.6f * d, t + 3f * d, lx + 4.4f * d, t + 16.5f * d, mPaint);
            c.drawRect(rx + 2.6f * d, t, rx + 4.4f * d, t + 14f * d, mPaint);
            // slanted beam
            Path beam = new Path();
            beam.moveTo(lx + 2.6f * d, t + 3f * d);
            beam.lineTo(rx + 4.4f * d, t);
            beam.lineTo(rx + 4.4f * d, t + 3.4f * d);
            beam.lineTo(lx + 2.6f * d, t + 6.4f * d);
            beam.close();
            c.drawPath(beam, mPaint);
            // note heads (tilted ovals)
            c.save();
            c.rotate(-20f, lx, t + 17f * d);
            mRect.set(lx - 1.8f * d, t + 14.6f * d, lx + 4.6f * d, t + 19.4f * d);
            c.drawOval(mRect, mPaint);
            c.restore();
            c.save();
            c.rotate(-20f, rx, t + 14.5f * d);
            mRect.set(rx - 1.8f * d, t + 12.1f * d, rx + 4.6f * d, t + 16.9f * d);
            c.drawOval(mRect, mPaint);
            c.restore();
        }
    }

    /** Faint curved rail the thumb rides on (baked into the rest cache). */
    private void renderTrack(Canvas c, int w, float d) {
        Path track = new Path();
        int steps = 24;
        float x0 = THUMB_W * 0.5f;
        float x1 = 320f - THUMB_W * 0.5f;
        for (int i = 0; i <= steps; i++) {
            float xd = x0 + (x1 - x0) * i / steps;
            float px = sx(xd, w);
            float py = (curveY(xd) - 3f) * d;
            if (i == 0) track.moveTo(px, py);
            else track.lineTo(px, py);
        }
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeWidth(1f * d);
        mPaint.setColor(0x33FFFFFF);
        c.drawPath(track, mPaint);
        mPaint.setStrokeCap(Paint.Cap.BUTT);
        mPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        ensureCaches(w, h, d);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mCachedRest, 0f, 0f, mPaint);
        if (mPressedZone == 0 || mPressedZone == 1) {
            canvas.drawBitmap(mCachedPressed[mPressedZone], buttonLeft(mPressedZone, w), 0f, mPaint);
        }
        drawThumb(canvas, w, d);
    }

    private void drawThumb(Canvas canvas, int w, float d) {
        // Stock: thumb left = trackWidth * pos, trackWidth = (x3 - x1) - thumbWidth
        float left = (320f - THUMB_W) * mScrollProg;
        for (int i = 0; i < THUMB_SEGS; i++) {
            float xa = left + THUMB_W * i / THUMB_SEGS;
            float xb = left + THUMB_W * (i + 1) / THUMB_SEGS;
            int k = i * 4;
            mThumbPts[k] = sx(xa, w);
            mThumbPts[k + 1] = (curveY(xa) - 3f) * d;
            mThumbPts[k + 2] = sx(xb, w);
            mThumbPts[k + 3] = (curveY(xb) - 3f) * d;
        }
        mPaint.setShader(null);
        // Butt caps keep drawLines on libn72hwui's batched quad path (no CPU cap tessellation)
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.BUTT);
        mPaint.setStrokeWidth(3f * d);
        mPaint.setColor(mScrollActive ? 0xFFFFFFFF : 0xE6F4F4F4);
        canvas.drawLines(mThumbPts, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }
}
