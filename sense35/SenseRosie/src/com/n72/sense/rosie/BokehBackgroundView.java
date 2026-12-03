package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * HTC Sense 3.5 live Bokeh wallpaper backdrop.
 * Pre-caches static backdrop gradient & bokeh orb sprites into compact bitmaps
 * for smooth multi-screen parallax on ARMv6 software rendering.
 */
public final class BokehBackgroundView extends View {
    public static final int THEME_SPECTRUM = 0;
    public static final int THEME_CHARCOAL = 1;
    public static final int THEME_EMERALD  = 2;

    private static final class Orb {
        final float xNorm, yNorm, radiusNorm, depth;
        final int coreColor, rimColor;
        final boolean hasRing;
        Bitmap cachedSprite;
        int cachedSize;
        int cachedTheme = -1;

        Orb(float x, float y, float r, float d, int core, int rim, boolean ring) {
            xNorm = x; yNorm = y; radiusNorm = r; depth = d;
            coreColor = core; rimColor = rim; hasRing = ring;
        }
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private Bitmap mBgBitmap;
    private int mWidth, mHeight;
    private int mTheme = THEME_SPECTRUM;
    private float mParallax = 0.5f;

    private static final Orb[] ORBS = {
        new Orb(0.14f, 0.24f, 0.26f, 0.25f, 0x3858A8FF, 0x1658A8FF, false),
        new Orb(0.32f, 0.38f, 0.20f, 0.45f, 0x3448E8B0, 0x2088FFD0, true),
        new Orb(0.56f, 0.22f, 0.25f, 0.35f, 0x3CFFE048, 0x1CFFE048, true),
        new Orb(0.84f, 0.34f, 0.28f, 0.28f, 0x40FF7828, 0x18FF8830, false),
        new Orb(0.76f, 0.56f, 0.21f, 0.55f, 0x38FFA830, 0x24FFD060, true),
        new Orb(0.46f, 0.55f, 0.16f, 0.65f, 0x34A0F848, 0x22C8FF70, true),
        new Orb(0.18f, 0.60f, 0.19f, 0.50f, 0x3440C4FF, 0x2080E0FF, true),
        new Orb(0.64f, 0.72f, 0.24f, 0.30f, 0x30C848FF, 0x14E080FF, false),
        new Orb(0.35f, 0.78f, 0.14f, 0.72f, 0x30FFFFFF, 0x24FFFFFF, true),
        new Orb(0.88f, 0.76f, 0.15f, 0.68f, 0x2EFFE880, 0x20FFF0A0, true),
        new Orb(0.24f, 0.48f, 0.08f, 0.85f, 0x3CFFFFFF, 0x30FFFFFF, true),
        new Orb(0.68f, 0.44f, 0.07f, 0.90f, 0x3CFFEA98, 0x2CFFF4B8, true),
    };

    public BokehBackgroundView(Context context) {
        super(context);
    }

    public void setTheme(int theme) {
        if (mTheme != theme) {
            mTheme = theme;
            if (mBgBitmap != null) { mBgBitmap.recycle(); mBgBitmap = null; }
            invalidate();
        }
    }

    public int getThemeId() {
        return mTheme;
    }

    public void setParallax(float scrollNorm) {
        mParallax = Math.max(0f, Math.min(1f, scrollNorm));
        invalidate();
    }

    private void ensureCachedBackground(int w, int h) {
        if (mBgBitmap != null && !mBgBitmap.isRecycled() && w == mWidth && h == mHeight) return;
        if (mBgBitmap != null) mBgBitmap.recycle();
        mWidth = w;
        mHeight = h;

        mBgBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(mBgBitmap);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);

        if (mTheme == THEME_CHARCOAL) {
            p.setShader(new LinearGradient(0, 0, w, h,
                new int[] { 0xFF151922, 0xFF222A36, 0xFF16242C, 0xFF0C0F14 },
                new float[] { 0f, 0.38f, 0.72f, 1f },
                Shader.TileMode.CLAMP));
        } else if (mTheme == THEME_EMERALD) {
            p.setShader(new LinearGradient(0, 0, w, h,
                new int[] { 0xFF062C22, 0xFF0D6A46, 0xFF5FA820, 0xFF0A3224 },
                new float[] { 0f, 0.35f, 0.72f, 1f },
                Shader.TileMode.CLAMP));
        } else {
            p.setShader(new LinearGradient(0, 0, w, h * 0.92f,
                new int[] { 0xFF0A2EA4, 0xFF0D6E94, 0xFF20B860, 0xFFAEE020, 0xFFE86A14, 0xFF422898 },
                new float[] { 0f, 0.22f, 0.44f, 0.64f, 0.84f, 1f },
                Shader.TileMode.CLAMP));
        }
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        if (mTheme == THEME_SPECTRUM) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(w * 0.56f, h * 0.36f, w * 0.72f,
                0x3CFFE060, 0x00FFE060, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }
    }

    private Bitmap ensureOrbSprite(Orb o, int rPx) {
        int dia = Math.max(16, rPx * 2);
        if (o.cachedSprite != null && !o.cachedSprite.isRecycled()
                && o.cachedSize == dia && o.cachedTheme == mTheme) {
            return o.cachedSprite;
        }
        if (o.cachedSprite != null) o.cachedSprite.recycle();

        Bitmap bmp = Bitmap.createBitmap(dia, dia, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float half = dia * 0.5f;
        float r = half - 1f;

        int core = o.coreColor;
        int rim = o.rimColor;
        if (mTheme == THEME_CHARCOAL) {
            core = (core & 0xFF000000) | 0x0088A4C0;
            rim  = (rim  & 0xFF000000) | 0x00B0C8E0;
        } else if (mTheme == THEME_EMERALD) {
            core = (core & 0xFF000000) | 0x007FE058;
            rim  = (rim  & 0xFF000000) | 0x00B8FF90;
        }

        p.setColor(0xFFFFFFFF);
        if (o.hasRing) {
            p.setShader(new RadialGradient(half, half, r,
                new int[] { core, rim, 0x00FFFFFF },
                new float[] { 0f, 0.80f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(half, half, r, p);
            p.setShader(null);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, r * 0.045f));
            p.setColor((rim & 0x00FFFFFF) | 0x3C000000);
            c.drawCircle(half, half, r * 0.82f, p);
        } else {
            p.setShader(new RadialGradient(half, half, r, core, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(half, half, r, p);
        }

        o.cachedSprite = bmp;
        o.cachedSize = dia;
        o.cachedTheme = mTheme;
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        ensureCachedBackground(w, h);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mBgBitmap, 0f, 0f, mPaint);

        float minDim = Math.min(w, h);
        float shift = (mParallax - 0.5f) * w * 0.30f;

        for (int i = 0; i < ORBS.length; i++) {
            Orb o = ORBS[i];
            int rPx = Math.round(o.radiusNorm * minDim);
            Bitmap sp = ensureOrbSprite(o, rPx);
            float cx = o.xNorm * w - shift * o.depth;
            float cy = o.yNorm * h;
            canvas.drawBitmap(sp, cx - sp.getWidth() * 0.5f, cy - sp.getHeight() * 0.5f, mPaint);
        }
    }
}
