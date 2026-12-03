package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Sense 3.5 rainbow-spectrum bokeh live backdrop (with Charcoal & Emerald themes).
 */
public final class BokehBackgroundView extends View {
    public static final int THEME_SPECTRUM = 0;
    public static final int THEME_CHARCOAL = 1;
    public static final int THEME_EMERALD  = 2;

    private int mTheme = THEME_SPECTRUM;
    private float mScrollNorm = 0.5f; // 0..1 across 5 panels for parallax
    private final Paint mBgPaint = new Paint();
    private final Paint mOrbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mLastW = -1;
    private int mLastH = -1;
    private int mLastTheme = -1;

    private static final float[][] ORBS = {
        { 0.72f, 0.20f, 0.34f, 0x38FFFFFF },
        { 0.25f, 0.34f, 0.28f, 0x2C90E0FF },
        { 0.80f, 0.54f, 0.38f, 0x36FFD070 },
        { 0.62f, 0.68f, 0.25f, 0x30FF90B8 },
        { 0.18f, 0.66f, 0.32f, 0x2855A0FF },
        { 0.48f, 0.44f, 0.22f, 0x24A8FF80 },
        { 0.86f, 0.84f, 0.26f, 0x2CFFA850 },
        { 0.35f, 0.86f, 0.24f, 0x2270C8FF },
    };

    public BokehBackgroundView(Context context) {
        super(context);
    }

    public void setTheme(int theme) {
        if (mTheme != theme) {
            mTheme = theme;
            mLastTheme = -1;
            invalidate();
        }
    }

    public int getThemeId() {
        return mTheme;
    }

    public void setParallax(float scrollNorm) {
        if (Math.abs(mScrollNorm - scrollNorm) > 0.002f) {
            mScrollNorm = scrollNorm;
            invalidate();
        }
    }

    private void ensureGradient(int w, int h) {
        if (w == mLastW && h == mLastH && mTheme == mLastTheme) {
            return;
        }
        mLastW = w;
        mLastH = h;
        mLastTheme = mTheme;

        int[] colors;
        float[] stops;
        if (mTheme == THEME_CHARCOAL) {
            colors = new int[] { 0xFF14181F, 0xFF232B36, 0xFF1C232B, 0xFF0E1217 };
            stops  = new float[] { 0.0f, 0.35f, 0.72f, 1.0f };
        } else if (mTheme == THEME_EMERALD) {
            colors = new int[] { 0xFF0A2E26, 0xFF1A6E4E, 0xFF4CA832, 0xFF0F2418 };
            stops  = new float[] { 0.0f, 0.38f, 0.72f, 1.0f };
        } else {
            // Classic HTC EVO / Sense 3.5 rainbow spectrum backdrop
            colors = new int[] {
                0xFF0A32A8,
                0xFF108A68,
                0xFF9EC024,
                0xFFE88618,
                0xFF2848B8,
                0xFFB83058
            };
            stops = new float[] { 0.0f, 0.24f, 0.48f, 0.68f, 0.86f, 1.0f };
        }
        mBgPaint.setShader(new LinearGradient(0, 0, w * 0.9f, h, colors, stops, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        ensureGradient(w, h);
        canvas.drawRect(0, 0, w, h, mBgPaint);

        // Subtle warm right-edge radial glow in Spectrum theme
        if (mTheme == THEME_SPECTRUM) {
            mOrbPaint.setShader(new RadialGradient(
                w * 0.88f, h * 0.55f, w * 0.75f,
                0x99FF9420, 0x00FF9420, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.88f, h * 0.55f, w * 0.75f, mOrbPaint);

            mOrbPaint.setShader(new RadialGradient(
                w * 0.22f, h * 0.58f, w * 0.65f,
                0xAA1848E0, 0x001848E0, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.22f, h * 0.58f, w * 0.65f, mOrbPaint);
        }

        float parallaxShift = (0.5f - mScrollNorm) * w * 0.22f;
        for (int i = 0; i < ORBS.length; i++) {
            float cx = ORBS[i][0] * w + parallaxShift * (0.4f + (i % 3) * 0.3f);
            float cy = ORBS[i][1] * h;
            float r = ORBS[i][2] * w;
            int color = (int) ORBS[i][3];
            if (mTheme == THEME_CHARCOAL) {
                color = (color & 0xFF000000) | 0x0088A8CC;
            } else if (mTheme == THEME_EMERALD) {
                color = (color & 0xFF000000) | 0x0090F080;
            }
            int edge = color & 0x00FFFFFF;
            mOrbPaint.setShader(new RadialGradient(cx, cy, r,
                new int[] { color, color, edge },
                new float[] { 0.0f, 0.72f, 1.0f },
                Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, mOrbPaint);
        }
        mOrbPaint.setShader(null);
    }
}
