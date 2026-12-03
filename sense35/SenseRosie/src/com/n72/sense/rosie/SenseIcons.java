package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * High-contrast skeuomorphic HTC Sense 3.5 procedural icons (every shader uses opaque 0xFFFFFFFF base).
 */
public final class SenseIcons {
    public static final int ICON_MUSIC = 0;
    public static final int ICON_PHOTOS = 1;
    public static final int ICON_BROWSER = 2;
    public static final int ICON_CLOCK = 3;
    public static final int ICON_CALC = 4;     // Used for Sense Carousel / Agenda card stack
    public static final int ICON_WEATHER = 5;
    public static final int ICON_SETTINGS = 6;
    public static final int ICON_LOCK = 7;

    private SenseIcons() {}

    public static Bitmap makeIcon(Context ctx, int kind, int sizePx) {
        int s = Math.max(36, sizePx);
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float m = s * 0.08f;
        float r = s * 0.21f;
        RectF box = new RectF(m, m, s - m, s - m);

        if (kind == ICON_CLOCK) {
            drawAnalogClockIcon(c, p, s);
            return bmp;
        }
        if (kind == ICON_CALC) {
            drawSenseCarouselStackIcon(c, p, s);
            return bmp;
        }

        // Cast drop shadow behind rounded icon tile
        p.setColor(0x5A000000);
        c.drawRoundRect(new RectF(m, m + s * 0.03f, s - m, s - m + s * 0.03f), r, r, p);

        // Rich skeuomorphic tile base
        int topCol, botCol;
        if (kind == ICON_MUSIC)         { topCol = 0xFF9BE622; botCol = 0xFF347408; }
        else if (kind == ICON_PHOTOS)   { topCol = 0xFFFFCC48; botCol = 0xFFD06A08; }
        else if (kind == ICON_BROWSER)  { topCol = 0xFF54C8FF; botCol = 0xFF1054A8; }
        else if (kind == ICON_WEATHER)  { topCol = 0xFF42AEF8; botCol = 0xFF1A4E98; }
        else if (kind == ICON_SETTINGS) { topCol = 0xFF8C96A4; botCol = 0xFF282E36; }
        else                            { topCol = 0xFF5E6876; botCol = 0xFF1E242E; }

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, m, 0, s - m, topCol, botCol, Shader.TileMode.CLAMP));
        c.drawRoundRect(box, r, r, p);
        p.setShader(null);

        // Glossy upper dome highlight
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, m, 0, s * 0.52f, 0x62FFFFFF, 0x06FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(m + 2, m + 1.5f, s - m - 2, s * 0.52f), r * 0.85f, r * 0.85f, p);
        p.setShader(null);

        // Crisp rim border
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s * 0.025f));
        p.setColor(0x88FFFFFF);
        c.drawRoundRect(box, r, r, p);
        p.setStyle(Paint.Style.FILL);

        // Foreground emblem per icon type
        float cx = s * 0.5f, cy = s * 0.5f;
        if (kind == ICON_MUSIC) {
            p.setColor(0x40000000);
            c.drawCircle(cx, cy + s * 0.02f, s * 0.25f, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx - s * 0.08f, cy + s * 0.13f, s * 0.085f, p);
            c.drawCircle(cx + s * 0.11f, cy + s * 0.08f, s * 0.085f, p);
            p.setStrokeWidth(s * 0.068f);
            p.setStyle(Paint.Style.STROKE);
            c.drawLine(cx - s * 0.015f, cy + s * 0.12f, cx - s * 0.015f, cy - s * 0.14f, p);
            c.drawLine(cx + s * 0.175f, cy + s * 0.07f, cx + s * 0.175f, cy - s * 0.19f, p);
            p.setStrokeWidth(s * 0.085f);
            c.drawLine(cx - s * 0.045f, cy - s * 0.13f, cx + s * 0.205f, cy - s * 0.19f, p);
            p.setStyle(Paint.Style.FILL);
        } else if (kind == ICON_PHOTOS) {
            // Crisp white Polaroid frame with scenic hills + sun
            c.save();
            c.rotate(-6f, cx, cy);
            p.setColor(0xFFFFFFFF);
            RectF card = new RectF(s * 0.23f, s * 0.24f, s * 0.77f, s * 0.76f);
            c.drawRoundRect(card, s * 0.04f, s * 0.04f, p);
            p.setColor(0xFFFFFFFF);
            p.setShader(new LinearGradient(0, s * 0.28f, 0, s * 0.62f, 0xFF38B8F8, 0xFFA4E8FF, Shader.TileMode.CLAMP));
            RectF win = new RectF(s * 0.28f, s * 0.29f, s * 0.72f, s * 0.62f);
            c.drawRect(win, p);
            p.setShader(null);
            p.setColor(0xFFFFD848);
            c.drawCircle(s * 0.61f, s * 0.39f, s * 0.06f, p);
            Path hill = new Path();
            hill.moveTo(s * 0.28f, s * 0.62f);
            hill.lineTo(s * 0.43f, s * 0.44f);
            hill.lineTo(s * 0.56f, s * 0.55f);
            hill.lineTo(s * 0.66f, s * 0.47f);
            hill.lineTo(s * 0.72f, s * 0.62f);
            hill.close();
            p.setColor(0xFF42A824);
            c.drawPath(hill, p);
            c.restore();
        } else if (kind == ICON_BROWSER) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(cx - s * 0.06f, cy - s * 0.06f, s * 0.30f,
                0xFF68D8FF, 0xFF0A4898, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, s * 0.27f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.032f);
            p.setColor(0xDDFFFFFF);
            c.drawCircle(cx, cy, s * 0.27f, p);
            c.drawOval(new RectF(cx - s * 0.13f, cy - s * 0.27f, cx + s * 0.13f, cy + s * 0.27f), p);
            c.drawLine(cx - s * 0.26f, cy, cx + s * 0.26f, cy, p);
            p.setStyle(Paint.Style.FILL);
        } else if (kind == ICON_WEATHER) {
            p.setColor(0xFFFFC828);
            c.drawCircle(cx + s * 0.09f, cy - s * 0.09f, s * 0.13f, p);
            Path cl = new Path();
            cl.addCircle(cx - s * 0.09f, cy + s * 0.07f, s * 0.11f, Path.Direction.CW);
            cl.addCircle(cx + s * 0.04f, cy + s * 0.02f, s * 0.14f, Path.Direction.CW);
            cl.addCircle(cx + s * 0.16f, cy + s * 0.08f, s * 0.10f, Path.Direction.CW);
            cl.addRoundRect(new RectF(cx - s * 0.18f, cy + s * 0.06f, cx + s * 0.23f, cy + s * 0.19f),
                s * 0.06f, s * 0.06f, Path.Direction.CW);
            p.setColor(0xFFFFFFFF);
            c.drawPath(cl, p);
        } else if (kind == ICON_SETTINGS) {
            p.setColor(0xFFF0F4F8);
            drawGear(c, p, cx, cy, s * 0.24f, 8);
            p.setColor(0xFF343C46);
            c.drawCircle(cx, cy, s * 0.095f, p);
            p.setColor(0xFF7FD21A);
            c.drawCircle(cx, cy, s * 0.045f, p);
        } else {
            p.setColor(0xFFFFFFFF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.065f);
            c.drawArc(new RectF(cx - s * 0.13f, cy - s * 0.25f, cx + s * 0.13f, cy + s * 0.02f), 180f, 180f, false, p);
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new RectF(cx - s * 0.19f, cy - s * 0.05f, cx + s * 0.19f, cy + s * 0.23f),
                s * 0.05f, s * 0.05f, p);
            p.setColor(0xFF7FD21A);
            c.drawCircle(cx, cy + s * 0.08f, s * 0.048f, p);
        }
        return bmp;
    }

    // HTC Sense classic metallic round analog clock (matches EVO 4G photo!)
    private static void drawAnalogClockIcon(Canvas c, Paint p, int s) {
        float cx = s * 0.5f, cy = s * 0.5f, outer = s * 0.42f;
        p.setColor(0x55000000);
        c.drawCircle(cx, cy + s * 0.03f, outer + s * 0.01f, p);

        // Silver metallic bezel
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - outer, 0, cy + outer,
            new int[] { 0xFFF8FAFC, 0xFFA4AEB8, 0xFF58606A, 0xFFDCE2E8 },
            null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, outer, p);
        p.setShader(null);

        // Cream/white recessed face
        float dialR = outer * 0.80f;
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - dialR, 0, cy + dialR,
            0xFFFDFEFE, 0xFFE2E6EC, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, dialR, p);
        p.setShader(null);

        // Subtle inner rim shadow
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.02f);
        p.setColor(0x88646C78);
        c.drawCircle(cx, cy, dialR, p);

        // 12/3/6/9 ticks
        p.setColor(0xFF282E36);
        p.setStrokeWidth(s * 0.028f);
        float tIn = dialR * 0.72f, tOut = dialR * 0.90f;
        c.drawLine(cx, cy - tOut, cx, cy - tIn, p);
        c.drawLine(cx, cy + tIn, cx, cy + tOut, p);
        c.drawLine(cx - tOut, cy, cx - tIn, cy, p);
        c.drawLine(cx + tIn, cy, cx + tOut, cy, p);

        // 10:10 black hands + red second hand
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(s * 0.048f);
        p.setColor(0xFF181C22);
        c.drawLine(cx, cy, cx - dialR * 0.42f, cy - dialR * 0.28f, p);
        p.setStrokeWidth(s * 0.038f);
        c.drawLine(cx, cy, cx + dialR * 0.56f, cy - dialR * 0.36f, p);
        p.setColor(0xFFD8241C);
        p.setStrokeWidth(s * 0.022f);
        c.drawLine(cx, cy, cx + dialR * 0.16f, cy + dialR * 0.62f, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(cx, cy, s * 0.042f, p);
    }

    // HTC red-header tear-off stacked deck icon (matches HTC Calendar/Agenda aesthetic in photo)
    private static void drawSenseCarouselStackIcon(Canvas c, Paint p, int s) {
        float m = s * 0.10f, r = s * 0.11f;
        p.setColor(0x55000000);
        c.drawRoundRect(new RectF(m, m + s * 0.04f, s - m, s - m + s * 0.04f), r, r, p);

        // Card base (crisp white paper stack)
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, m, 0, s - m, 0xFFFFFFFF, 0xFFD4DAE2, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(m, m, s - m, s - m), r, r, p);
        p.setShader(null);

        // Glossy crimson header bar
        canvasClipTopHeader(c, p, m, s - m, m + s * 0.25f, r);

        // Stacked mini Carousel/card ribbons on cream body
        p.setColor(0xFF2888D8);
        c.drawRoundRect(new RectF(s * 0.24f, s * 0.44f, s * 0.76f, s * 0.57f), s * 0.03f, s * 0.03f, p);
        p.setColor(0xFF7AD018);
        c.drawRoundRect(new RectF(s * 0.24f, s * 0.62f, s * 0.64f, s * 0.74f), s * 0.03f, s * 0.03f, p);
    }

    private static void canvasClipTopHeader(Canvas c, Paint p, float left, float right, float bot, float r) {
        c.save();
        c.clipRect(left, left, right, bot);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, left, 0, bot, 0xFFF03C2E, 0xFF98140C, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(left, left, right, bot + r), r, r, p);
        p.setShader(null);
        c.restore();
    }

    private static void drawGear(Canvas c, Paint p, float cx, float cy, float r, int teeth) {
        c.drawCircle(cx, cy, r * 0.72f, p);
        for (int i = 0; i < teeth; i++) {
            double ang = (2.0 * Math.PI * i) / teeth;
            float tx = cx + (float) Math.cos(ang) * r * 0.76f;
            float ty = cy + (float) Math.sin(ang) * r * 0.76f;
            c.drawCircle(tx, ty, r * 0.19f, p);
        }
    }
}
