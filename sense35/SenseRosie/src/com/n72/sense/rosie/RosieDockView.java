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
 * Clean-room Full HTC Sense 3.5 Rosie 3-button curved glass arch dock (320x480 HVGA):
 * - Neutral smoked-silver outer arch (48dp base height + 6dp headroom = 54dp view, 18dp rise)
 *   with crisp dy=0/dy=1 specular rim, upper silver gloss, sharp break, and dark base.
 * - Three separate inset glossy piano-black pill wells separated by silver channels:
 *   Left: All Apps "(^)"  |  Center: Music note + "Music" (15sp)  |  Right: Personalize "+".
 * - HTC lime pressed gradient on each pill independently.
 * - Curved 250dp translucent page rail + glowing 26dp white thumb 2dp above the arch
 *   (batched Cap.BUTT drawLines, allocation-free in onDraw).
 * All strict Java 6 / Android API 10.
 */
public final class RosieDockView extends View {
    public interface Listener {
        void onAppsClicked();
        void onCenterClicked();
        void onPersonalizeClicked();
    }

    private static final float DESIGN_W = 320f;
    private static final float ARCH_BASE_H = 48f;
    private static final float ARCH_RISE = 18f;
    private static final float THUMB_W = 26f;
    private static final float RAIL_W = 250f;
    private static final int THUMB_SEGS = 4;

    // Pill horizontal bounds in 320-wide design coordinates
    private static final float[] PILL_L = { 6f, 85f, 242f };
    private static final float[] PILL_R = { 77f, 234f, 313f };
    private static final float SPLIT_01 = 81f;
    private static final float SPLIT_12 = 239f;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private Listener mListener;
    private int mPressedZone = -1; // 0=left (All apps), 1=center (Music), 2=right (Personalize)

    private Bitmap mCachedRest;
    private final Bitmap[] mCachedPressed = new Bitmap[3];
    private final int[] mPressedLeft = new int[3];
    private int mCacheW, mCacheH;

    private float mScrollProg = 0.5f;
    private boolean mScrollActive = false;
    private final float[] mThumbPts = new float[THUMB_SEGS * 4];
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
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int zone = hitTest(event.getX(), event.getY());
        int action = event.getAction() & MotionEvent.ACTION_MASK;
        if (action == MotionEvent.ACTION_DOWN) {
            mPressedZone = zone;
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (zone != mPressedZone && mPressedZone >= 0) {
                mPressedZone = -1;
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
        if (w <= 0 || h <= 0 || y < 0 || y > h || x < 0 || x > w) return -1;
        float xDesign = x * (DESIGN_W / w);
        if (xDesign < SPLIT_01) return 0;
        if (xDesign < SPLIT_12) return 1;
        return 2;
    }

    /** Neutral curved arch top edge in view pixels: parabola dipping 18dp toward sides. */
    private static float archY(float x, int w, int h, float d) {
        float cx = w * 0.5f;
        float t = (x - cx) / Math.max(1f, cx);
        float baseTop = h - ARCH_BASE_H * d;
        return baseTop + ARCH_RISE * d * t * t;
    }

    private static float sx(float designX, int w) {
        return designX * (w / DESIGN_W);
    }

    private void ensureCaches(int w, int h, float d) {
        if (mCachedRest != null && !mCachedRest.isRecycled() && mCacheW == w && mCacheH == h) return;
        recycleCaches();
        mCacheW = w;
        mCacheH = h;

        mCachedRest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(mCachedRest);
        renderArch(c, w, h, d);
        for (int i = 0; i < 3; i++) {
            renderPill(c, i, w, h, d, false, 0f);
        }
        renderTrack(c, w, h, d);

        for (int i = 0; i < 3; i++) {
            int pl = Math.max(0, (int) Math.floor(sx(PILL_L[i], w)) - 1);
            int pr = Math.min(w, (int) Math.ceil(sx(PILL_R[i], w)) + 2);
            int bw = Math.max(1, pr - pl);
            mPressedLeft[i] = pl;
            mCachedPressed[i] = Bitmap.createBitmap(bw, h, Bitmap.Config.ARGB_8888);
            Canvas pc = new Canvas(mCachedPressed[i]);
            renderPill(pc, i, w, h, d, true, pl);
        }
    }

    private void recycleCaches() {
        if (mCachedRest != null) mCachedRest.recycle();
        mCachedRest = null;
        for (int i = 0; i < 3; i++) {
            if (mCachedPressed[i] != null) mCachedPressed[i].recycle();
            mCachedPressed[i] = null;
        }
    }

    /** Builds filled path underneath archY(x) + dy down to bot. */
    private static Path buildArchBand(int w, int h, float d, float dy, float bot) {
        Path p = new Path();
        int steps = 40;
        for (int i = 0; i <= steps; i++) {
            float x = w * i / (float) steps;
            float y = archY(x, w, h, d) + dy;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        p.lineTo(w, bot);
        p.lineTo(0, bot);
        p.close();
        return p;
    }

    /** Builds a 1px parabolic stroke path at archY(x) + dy. */
    private static Path buildArchLine(int w, int h, float d, float dy, float x0, float x1, int steps) {
        Path p = new Path();
        for (int i = 0; i <= steps; i++) {
            float x = x0 + (x1 - x0) * i / (float) steps;
            float y = archY(x, w, h, d) + dy;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        return p;
    }

    /** Neutral smoked-silver outer arch (no blue cast). */
    private void renderArch(Canvas c, int w, int h, float d) {
        float topCenter = h - ARCH_BASE_H * d;
        float breakCenter = topCenter + 16f * d;
        float baseCenter = topCenter + 28f * d;

        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);

        // Soft upper drop shadow on headroom just above the glass lip
        Path outerShadow = buildArchLine(w, h, d, -1f * d, 0f, w, 40);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1.5f, 2f * d));
        mPaint.setColor(0x28000000);
        c.drawPath(outerShadow, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Full arch upper smoked-silver gloss (#D8889090 -> #D8686860)
        Path fullArch = buildArchBand(w, h, d, 0f, h);
        c.save();
        c.clipPath(fullArch);

        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0f, topCenter, 0f, breakCenter,
            0xD8889090, 0xD8686860, Shader.TileMode.CLAMP));
        c.drawRect(0f, topCenter - 2f * d, w, h, mPaint);

        // Sharp break band (#E0586060 -> #E8383838 -> #F0202020)
        Path breakBand = buildArchBand(w, h, d, 16f * d, h);
        mPaint.setShader(new LinearGradient(0f, breakCenter, 0f, baseCenter,
            new int[] { 0xE0586060, 0xE8383838, 0xF0202020 },
            new float[] { 0f, 0.35f, 1f }, Shader.TileMode.CLAMP));
        c.drawPath(breakBand, mPaint);

        // Deep charcoal base (#F0202020 -> #F5101018)
        Path baseBand = buildArchBand(w, h, d, 28f * d, h);
        mPaint.setShader(new LinearGradient(0f, baseCenter, 0f, h,
            0xF0202020, 0xF5101018, Shader.TileMode.CLAMP));
        c.drawPath(baseBand, mPaint);
        mPaint.setShader(null);
        c.restore();

        // Neutral specular lip: dy=0 #33F8FCF8, dy=1 #FFC0C0C0
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(0x33F8FCF8);
        c.drawPath(buildArchLine(w, h, d, 0.5f, 0f, w, 40), mPaint);
        mPaint.setColor(0xFFC0C0C0);
        c.drawPath(buildArchLine(w, h, d, 1.5f * Math.max(1f, d), 0f, w, 40), mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }

    /** Builds a rounded pill path whose top contour follows the arch curve with a silver bezel inset. */
    private static Path buildPillPath(float x0, float x1, float originX, int w, int h, float d, float r) {
        float insetTop = 4.5f * d;
        float bot = h - 3.5f * d;
        float rad = Math.min(r, (x1 - x0) * 0.28f);
        int steps = 16;

        Path p = new Path();
        // Top-left corner start
        float yl = archY(x0 + originX, w, h, d) + insetTop;
        float yr = archY(x1 + originX, w, h, d) + insetTop;
        float xlInner = x0 + rad;
        float xrInner = x1 - rad;
        float yTopL = archY(xlInner + originX, w, h, d) + insetTop;
        float yTopR = archY(xrInner + originX, w, h, d) + insetTop;

        p.moveTo(x0, Math.min(bot - rad, yl + rad));
        p.quadTo(x0, yl, xlInner, yTopL);
        for (int i = 1; i <= steps; i++) {
            float px = xlInner + (xrInner - xlInner) * i / (float) steps;
            float py = archY(px + originX, w, h, d) + insetTop;
            p.lineTo(px, py);
        }
        p.quadTo(x1, yr, x1, Math.min(bot - rad, yr + rad));
        p.lineTo(x1, bot - rad);
        p.quadTo(x1, bot, x1 - rad, bot);
        p.lineTo(x0 + rad, bot);
        p.quadTo(x0, bot, x0, bot - rad);
        p.close();
        return p;
    }

    /** Renders one glossy inset pill well (originX shifts drawing for cropped pressed bitmaps). */
    private void renderPill(Canvas c, int idx, int w, int h, float d, boolean pressed, float originX) {
        float x0 = sx(PILL_L[idx], w) - originX;
        float x1 = sx(PILL_R[idx], w) - originX;
        float r = 8f * d;
        float bot = h - 3.5f * d;
        float cxGlobal = (PILL_L[idx] + PILL_R[idx]) * 0.5f;
        float topMid = archY(sx(cxGlobal, w), w, h, d) + 4.5f * d;
        float stepY = topMid + (bot - topMid) * 0.48f;

        Path pill = buildPillPath(x0, x1, originX, w, h, d, r);

        // Subtle recessed silver bevel halo under/around the pill well
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.5f * d));
        mPaint.setColor(0x66DCDCDC);
        c.drawPath(pill, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        c.save();
        c.clipPath(pill);
        mPaint.setColor(0xFFFFFFFF);
        if (pressed) {
            mPaint.setShader(new LinearGradient(0f, topMid, 0f, stepY,
                0xFFB9EF39, 0xFF8FC419, Shader.TileMode.CLAMP));
            c.drawRect(x0, topMid - 14f * d, x1, stepY, mPaint);
            mPaint.setShader(new LinearGradient(0f, stepY, 0f, bot,
                0xFF6BA50F, 0xFF4D790E, Shader.TileMode.CLAMP));
            c.drawRect(x0, stepY, x1, bot + 2f * d, mPaint);
            mPaint.setShader(null);
        } else {
            int hiTop = (idx == 1) ? 0xFF686868 : 0xFF505458;
            int hiBot = (idx == 1) ? 0xFF404040 : 0xFF383C38;
            int loTop = (idx == 1) ? 0xFF181C18 : 0xFF181010;
            int loBot = (idx == 1) ? 0xFF080808 : 0xFF100C10;
            mPaint.setShader(new LinearGradient(0f, topMid - 8f * d, 0f, stepY,
                hiTop, hiBot, Shader.TileMode.CLAMP));
            c.drawRect(x0, topMid - 14f * d, x1, stepY, mPaint);
            mPaint.setShader(new LinearGradient(0f, stepY, 0f, bot,
                loTop, loBot, Shader.TileMode.CLAMP));
            c.drawRect(x0, stepY, x1, bot + 2f * d, mPaint);
            mPaint.setShader(null);
        }

        // Curved top inner specular catch-light inside the pill
        int specSteps = 14;
        Path specLine = new Path();
        for (int i = 0; i <= specSteps; i++) {
            float px = x0 + 3f * d + ((x1 - x0) - 6f * d) * i / (float) specSteps;
            float py = archY(px + originX, w, h, d) + 5.6f * d;
            if (i == 0) specLine.moveTo(px, py);
            else specLine.lineTo(px, py);
        }
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(pressed ? 0xB8EFFF9C : 0x55FFFFFF);
        c.drawPath(specLine, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
        c.restore();

        // Crisp dark outline framing the piano-black pill
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(pressed ? 0xCC335008 : 0xD80A0A0C);
        c.drawPath(pill, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Embossed glyph/label centered inside pill body
        float cx = (x0 + x1) * 0.5f;
        float cy = (topMid + bot) * 0.5f + 0.5f * d;
        if (idx == 0) {
            drawAllAppsCaret(c, cx, cy, d);
        } else if (idx == 1) {
            drawCenterMusic(c, cx, cy, d);
        } else {
            drawPlusGlyph(c, cx, cy, d);
        }
    }

    /** Left button embossed upward caret glyph "(^)". */
    private void drawAllAppsCaret(Canvas c, float cx, float cy, float d) {
        float hw = 7.5f * d;
        float hh = 4.2f * d;
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeJoin(Paint.Join.ROUND);
        mPaint.setStrokeWidth(Math.max(2f, 2.6f * d));

        for (int pass = 0; pass < 2; pass++) {
            float off = (pass == 0) ? 1f * d : 0f;
            mPaint.setColor(pass == 0 ? 0xBF000000 : 0xFFF2F2F2);
            Path chev = new Path();
            chev.moveTo(cx - hw, cy + hh + off);
            chev.lineTo(cx, cy - hh + off);
            chev.lineTo(cx + hw, cy + hh + off);
            c.drawPath(chev, mPaint);
        }
        mPaint.setStrokeCap(Paint.Cap.BUTT);
        mPaint.setStrokeJoin(Paint.Join.MITER);
        mPaint.setStyle(Paint.Style.FILL);
    }

    /** Center button embossed beamed eighth-note + "Music" label (15sp). */
    private void drawCenterMusic(Canvas c, float cx, float cy, float d) {
        mTextPaint.setShader(null);
        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextSize(15f * d);
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        String label = "Music";
        float labelW = mTextPaint.measureText(label);
        float noteW = 16f * d;
        float gap = 7f * d;
        float totalW = noteW + gap + labelW;
        float startX = cx - totalW * 0.5f;

        // Beamed note pair (1px #BF000000 drop shadow, #FFF2F2F2 fill)
        float noteTop = cy - 8.5f * d;
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        for (int pass = 0; pass < 2; pass++) {
            float off = (pass == 0) ? 1f * d : 0f;
            mPaint.setColor(pass == 0 ? 0xBF000000 : 0xFFF2F2F2);
            float lx = startX + 2f * d + off;
            float rx = startX + 12f * d + off;
            float t = noteTop + off;
            // stems
            c.drawRect(lx + 2.2f * d, t + 2.5f * d, lx + 3.8f * d, t + 14.5f * d, mPaint);
            c.drawRect(rx + 2.2f * d, t, rx + 3.8f * d, t + 12.2f * d, mPaint);
            // slanted beam
            Path beam = new Path();
            beam.moveTo(lx + 2.2f * d, t + 2.5f * d);
            beam.lineTo(rx + 3.8f * d, t);
            beam.lineTo(rx + 3.8f * d, t + 3.1f * d);
            beam.lineTo(lx + 2.2f * d, t + 5.6f * d);
            beam.close();
            c.drawPath(beam, mPaint);
            // note heads
            c.save();
            c.rotate(-20f, lx + 0.8f * d, t + 14.8f * d);
            mRect.set(lx - 1.8f * d, t + 12.8f * d, lx + 3.8f * d, t + 16.8f * d);
            c.drawOval(mRect, mPaint);
            c.restore();
            c.save();
            c.rotate(-20f, rx + 0.8f * d, t + 12.5f * d);
            mRect.set(rx - 1.8f * d, t + 10.5f * d, rx + 3.8f * d, t + 14.5f * d);
            c.drawOval(mRect, mPaint);
            c.restore();
        }

        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
        mTextPaint.setColor(0xFFF2F2F2);
        mTextPaint.setShadowLayer(1f, 0f, 1f * d, 0xBF000000);
        c.drawText(label, startX + noteW + gap, baseline, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    /** Right button embossed Personalize "+" glyph. */
    private void drawPlusGlyph(Canvas c, float cx, float cy, float d) {
        float arm = 7.5f * d;
        float thick = Math.max(2f, 2.6f * d);
        float half = thick * 0.5f;
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        for (int pass = 0; pass < 2; pass++) {
            float off = (pass == 0) ? 1f * d : 0f;
            mPaint.setColor(pass == 0 ? 0xBF000000 : 0xFFF2F2F2);
            mRect.set(cx - arm, cy - half + off, cx + arm, cy + half + off);
            c.drawRoundRect(mRect, 1f * d, 1f * d, mPaint);
            mRect.set(cx - half, cy - arm + off, cx + half, cy + arm + off);
            c.drawRoundRect(mRect, 1f * d, 1f * d, mPaint);
        }
    }

    /** Translucent 250dp page rail 2dp above the arch curve. */
    private void renderTrack(Canvas c, int w, int h, float d) {
        float x0 = sx((DESIGN_W - RAIL_W) * 0.5f, w);
        float x1 = sx((DESIGN_W + RAIL_W) * 0.5f, w);
        Path track = buildArchLine(w, h, d, -2.5f * d, x0, x1, 28);
        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeWidth(Math.max(1f, 1.5f * d));
        mPaint.setColor(0x40FFFFFF);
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
        if (mPressedZone >= 0 && mPressedZone < 3 && mCachedPressed[mPressedZone] != null) {
            canvas.drawBitmap(mCachedPressed[mPressedZone], mPressedLeft[mPressedZone], 0f, mPaint);
        }
        drawThumb(canvas, w, h, d);
    }

    private void drawThumb(Canvas canvas, int w, int h, float d) {
        float railLeft = (DESIGN_W - RAIL_W) * 0.5f;
        float left = railLeft + (RAIL_W - THUMB_W) * mScrollProg;
        for (int i = 0; i < THUMB_SEGS; i++) {
            float xa = sx(left + THUMB_W * i / THUMB_SEGS, w);
            float xb = sx(left + THUMB_W * (i + 1) / THUMB_SEGS, w);
            int k = i * 4;
            mThumbPts[k] = xa;
            mThumbPts[k + 1] = archY(xa, w, h, d) - 2.5f * d;
            mThumbPts[k + 2] = xb;
            mThumbPts[k + 3] = archY(xb, w, h, d) - 2.5f * d;
        }
        mPaint.setShader(null);
        // Butt caps keep drawLines on libn72hwui's batched quad path (zero CPU cap tessellation)
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.BUTT);
        if (mScrollActive) {
            mPaint.setStrokeWidth(5.5f * d);
            mPaint.setColor(0x44FFFFFF);
            canvas.drawLines(mThumbPts, mPaint);
        }
        mPaint.setStrokeWidth(2.8f * d);
        mPaint.setColor(mScrollActive ? 0xFFFFFFFF : 0xE6F4F4F4);
        canvas.drawLines(mThumbPts, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }
}
