package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.view.View;

/**
 * HTC Sense 3.5 EVO 4G bokeh wallpaper.
 * Pre-renders the entire cobalt -> emerald -> violet -> amber gradient and soft creamy
 * bokeh discs ONCE into a single opaque RGB_565 panning strip for zero overdraw on ARMv6.
 */
public final class BokehBackgroundView extends View {
    public static final int THEME_SPECTRUM = 0;
    public static final int THEME_CHARCOAL = 1;
    public static final int THEME_EMERALD  = 2;

    // Soft creamy bokeh discs (x in 0..1 across panning width, y in 0..1, radius, inner/outer ARGB)
    private static final float[][] DISCS = {
        { 0.14f, 0.25f, 0.24f, 0x3660A8FF, 0x0060A8FF },
        { 0.30f, 0.42f, 0.18f, 0x2E70E8C8, 0x0070E8C8 },
        { 0.48f, 0.22f, 0.22f, 0x38D0F070, 0x00D0F070 },
        { 0.72f, 0.30f, 0.24f, 0x3CFF9C48, 0x00FF9C48 },
        { 0.64f, 0.60f, 0.19f, 0x42FFA870, 0x00FFA870 },
        { 0.56f, 0.56f, 0.13f, 0x38FFFFFF, 0x00FFFFFF },
        { 0.34f, 0.62f, 0.17f, 0x3460D4FF, 0x0060D4FF },
        { 0.80f, 0.68f, 0.22f, 0x40FF8038, 0x00FF8038 },
        { 0.20f, 0.76f, 0.14f, 0x309890FF, 0x009890FF },
        { 0.46f, 0.74f, 0.15f, 0x34FF78D0, 0x00FF78D0 },
        { 0.68f, 0.78f, 0.12f, 0x36FFE890, 0x00FFE890 },
        { 0.24f, 0.48f, 0.08f, 0x30FFFFFF, 0x00FFFFFF },
    };

    private Bitmap mPanBmp;
    private int mWidth, mHeight, mPanSlack;
    private int mTheme = THEME_SPECTRUM;
    private float mParallax = 0.5f;
    private int mLastXOff = -1;
    private final Rect mSrc = new Rect();
    private final Rect mDst = new Rect();

    public BokehBackgroundView(Context context) {
        super(context);
    }

    public void setTheme(int theme) {
        if (mTheme != theme) {
            mTheme = theme;
            mLastXOff = -1;
            if (mPanBmp != null) { mPanBmp.recycle(); mPanBmp = null; }
            invalidate();
        }
    }

    public int getThemeId() {
        return mTheme;
    }

    public void setParallax(float scrollNorm) {
        float clamped = Math.max(0f, Math.min(1f, scrollNorm));
        if (mPanBmp != null && !mPanBmp.isRecycled()) {
            int nextOff = Math.round(clamped * mPanSlack);
            mParallax = clamped;
            if (nextOff != mLastXOff) {
                invalidate();
            }
            return;
        }
        mParallax = clamped;
        invalidate();
    }

    private void ensurePanBitmap(int w, int h) {
        if (mPanBmp != null && !mPanBmp.isRecycled() && w == mWidth && h == mHeight) return;
        if (mPanBmp != null) mPanBmp.recycle();
        mWidth = w;
        mHeight = h;
        mPanSlack = Math.max(48, Math.round(w * 0.28f));
        int pw = w + mPanSlack;

        // Opaque RGB_565 panning strip: ~390 KB instead of multi-MB ARGB sprites
        mPanBmp = Bitmap.createBitmap(pw, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(mPanBmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);

        if (mTheme == THEME_CHARCOAL) {
            p.setShader(new LinearGradient(0, 0, pw, h,
                new int[] { 0xFF131720, 0xFF202836, 0xFF15222C, 0xFF0A0D12 },
                new float[] { 0f, 0.38f, 0.72f, 1f }, Shader.TileMode.CLAMP));
        } else if (mTheme == THEME_EMERALD) {
            p.setShader(new LinearGradient(0, 0, pw, h,
                new int[] { 0xFF062A20, 0xFF0E6844, 0xFF5FA820, 0xFF082E22 },
                new float[] { 0f, 0.35f, 0.72f, 1f }, Shader.TileMode.CLAMP));
        } else {
            // Exact HTC EVO 4G spatial spectrum: deep cobalt left -> cyan-emerald upper-mid -> fiery amber right
            p.setShader(new LinearGradient(0, 0, pw, h * 0.78f,
                new int[] { 0xFF061E98, 0xFF0E42D8, 0xFF148C78, 0xFFE68C14, 0xFFD45210 },
                new float[] { 0f, 0.34f, 0.56f, 0.82f, 1f }, Shader.TileMode.CLAMP));
        }
        c.drawRect(0, 0, pw, h, p);

        if (mTheme == THEME_SPECTRUM) {
            // Lower-left deep royal cobalt anchor (keeps bottom-left icons over rich blue)
            p.setShader(new RadialGradient(pw * 0.14f, h * 0.80f, pw * 0.56f,
                0xA0082498, 0x00082498, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, pw, h, p);
            // Upper-right emerald/lime sweep
            p.setShader(new RadialGradient(pw * 0.80f, h * 0.24f, pw * 0.42f,
                0x9080E020, 0x0080E020, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, pw, h, p);
            // Lower-right fiery tangerine glow
            p.setShader(new RadialGradient(pw * 0.86f, h * 0.78f, pw * 0.44f,
                0xB0F07010, 0x00F07010, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, pw, h, p);
            // Signature rose-coral/magenta optical bloom behind lower-mid shortcuts
            p.setShader(new RadialGradient(pw * 0.56f, h * 0.74f, Math.min(w, h) * 0.38f,
                0x88E03C78, 0x00E03C78, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, pw, h, p);
        }

        float minDim = Math.min(w, h);
        for (int i = 0; i < DISCS.length; i++) {
            float[] d = DISCS[i];
            float cx = d[0] * pw;
            float cy = d[1] * h;
            float r = d[2] * minDim;
            int inner = (int) d[3];
            int outer = (int) d[4];
            if (mTheme == THEME_CHARCOAL) {
                inner = (inner & 0xFF000000) | 0x0088A4C0;
                outer = (outer & 0xFF000000) | 0x0088A4C0;
            } else if (mTheme == THEME_EMERALD) {
                inner = (inner & 0xFF000000) | 0x0088F060;
                outer = (outer & 0xFF000000) | 0x0088F060;
            }
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(cx, cy, r,
                new int[] { inner, inner, outer },
                new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
        }

        float[][] edgeRings = {
            { 0.18f, 0.22f, 0.16f, 0x3688CCFF },
            { 0.44f, 0.32f, 0.19f, 0x32A8F078 },
            { 0.72f, 0.26f, 0.17f, 0x36FFC460 },
            { 0.32f, 0.64f, 0.14f, 0x3270B8FF },
            { 0.60f, 0.72f, 0.15f, 0x36FFA860 },
            { 0.46f, 0.78f, 0.11f, 0x32FF78C0 },
        };
        for (int i = 0; i < edgeRings.length; i++) {
            float[] er = edgeRings[i];
            float cx = er[0] * pw, cy = er[1] * h, r = er[2] * minDim;
            int col = (int) er[3];
            if (mTheme == THEME_CHARCOAL) col = (col & 0xFF000000) | 0x0090ACC8;
            else if (mTheme == THEME_EMERALD) col = (col & 0xFF000000) | 0x008AF060;
            int faint = (col & 0x00FFFFFF) | 0x10000000;
            int zero = col & 0x00FFFFFF;
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(cx, cy, r,
                new int[] { faint, faint, col, zero },
                new float[] { 0f, 0.80f, 0.93f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
        }
        p.setShader(null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        ensurePanBitmap(w, h);
        int xOff = Math.round(mParallax * mPanSlack);
        mLastXOff = xOff;
        mSrc.set(xOff, 0, xOff + w, h);
        mDst.set(0, 0, w, h);
        canvas.drawBitmap(mPanBmp, mSrc, mDst, null);
    }
}
