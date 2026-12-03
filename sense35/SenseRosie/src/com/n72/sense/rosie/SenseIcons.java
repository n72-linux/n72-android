package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Procedural glossy HTC Sense 3.5 icon generator for built-in shortcuts and drawer fallback.
 */
public final class SenseIcons {
    public static final int ICON_MUSIC = 0;
    public static final int ICON_PHOTOS = 1;
    public static final int ICON_BROWSER = 2;
    public static final int ICON_CLOCK = 3;
    public static final int ICON_CALC = 4;
    public static final int ICON_WEATHER = 5;
    public static final int ICON_SETTINGS = 6;
    public static final int ICON_LOCK = 7;

    private SenseIcons() {}

    public static Bitmap makeIcon(Context ctx, int kind, int sizePx) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float s = sizePx;
        RectF r = new RectF(s * 0.08f, s * 0.08f, s * 0.92f, s * 0.92f);

        int cTop = 0xFF4C92E8;
        int cBot = 0xFF1E4C9A;
        if (kind == ICON_MUSIC) { cTop = 0xFF7FD21A; cBot = 0xFF3E7806; }
        else if (kind == ICON_PHOTOS) { cTop = 0xFFF2B638; cBot = 0xFFC26410; }
        else if (kind == ICON_BROWSER) { cTop = 0xFF42B8F0; cBot = 0xFF145CA0; }
        else if (kind == ICON_CLOCK) { cTop = 0xFF505A66; cBot = 0xFF1C2128; }
        else if (kind == ICON_CALC) { cTop = 0xFF66B870; cBot = 0xFF286C34; }
        else if (kind == ICON_WEATHER) { cTop = 0xFF56B0F4; cBot = 0xFF2064B8; }
        else if (kind == ICON_SETTINGS) { cTop = 0xFF7B8592; cBot = 0xFF363C44; }
        else if (kind == ICON_LOCK) { cTop = 0xFF8C5CE6; cBot = 0xFF44248E; }

        // Soft drop shadow
        p.setColor(0x55000000);
        c.drawRoundRect(new RectF(r.left, r.top + s * 0.04f, r.right, r.bottom + s * 0.05f),
                        s * 0.22f, s * 0.22f, p);

        // Rounded glossy tile
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, cTop, cBot, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, s * 0.22f, s * 0.22f, p);
        p.setShader(null);

        // Top gloss highlight
        RectF gloss = new RectF(r.left + s * 0.04f, r.top + s * 0.03f,
                                r.right - s * 0.04f, s * 0.48f);
        p.setShader(new LinearGradient(0, gloss.top, 0, gloss.bottom, 0x70FFFFFF, 0x10FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(gloss, s * 0.18f, s * 0.18f, p);
        p.setShader(null);

        // Crisp rim
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, s * 0.03f));
        p.setColor(0x88FFFFFF);
        c.drawRoundRect(r, s * 0.22f, s * 0.22f, p);
        p.setStyle(Paint.Style.FILL);

        // Glyph
        p.setColor(0xFFFFFFFF);
        float cx = s * 0.5f;
        float cy = s * 0.52f;
        if (kind == ICON_MUSIC) {
            c.drawCircle(cx - s * 0.10f, cy + s * 0.12f, s * 0.085f, p);
            c.drawCircle(cx + s * 0.11f, cy + s * 0.09f, s * 0.085f, p);
            c.drawRect(cx - s * 0.055f, cy - s * 0.16f, cx - s * 0.01f, cy + s * 0.12f, p);
            c.drawRect(cx + s * 0.155f, cy - s * 0.19f, cx + s * 0.20f, cy + s * 0.09f, p);
            c.drawRect(cx - s * 0.055f, cy - s * 0.20f, cx + s * 0.20f, cy - s * 0.11f, p);
        } else if (kind == ICON_PHOTOS) {
            p.setColor(0xFFFFEEAA);
            c.drawCircle(cx - s * 0.12f, cy - s * 0.10f, s * 0.08f, p);
            p.setColor(0xFFFFFFFF);
            Path m = new Path();
            m.moveTo(cx - s * 0.22f, cy + s * 0.18f);
            m.lineTo(cx - s * 0.04f, cy - s * 0.04f);
            m.lineTo(cx + s * 0.08f, cy + s * 0.08f);
            m.lineTo(cx + s * 0.16f, cy - s * 0.02f);
            m.lineTo(cx + s * 0.24f, cy + s * 0.18f);
            m.close();
            c.drawPath(m, p);
        } else if (kind == ICON_BROWSER) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.05f);
            c.drawCircle(cx, cy, s * 0.22f, p);
            c.drawOval(new RectF(cx - s * 0.11f, cy - s * 0.22f, cx + s * 0.11f, cy + s * 0.22f), p);
            c.drawLine(cx - s * 0.22f, cy, cx + s * 0.22f, cy, p);
            p.setStyle(Paint.Style.FILL);
        } else if (kind == ICON_CLOCK) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.05f);
            c.drawCircle(cx, cy, s * 0.22f, p);
            c.drawLine(cx, cy, cx, cy - s * 0.14f, p);
            c.drawLine(cx, cy, cx + s * 0.11f, cy + s * 0.05f, p);
            p.setStyle(Paint.Style.FILL);
        } else if (kind == ICON_CALC) {
            float g = s * 0.09f;
            c.drawRect(cx - g * 1.8f, cy - g * 1.8f, cx - g * 0.2f, cy - g * 0.2f, p);
            c.drawRect(cx + g * 0.2f, cy - g * 1.8f, cx + g * 1.8f, cy - g * 0.2f, p);
            c.drawRect(cx - g * 1.8f, cy + g * 0.2f, cx - g * 0.2f, cy + g * 1.8f, p);
            p.setColor(0xFFFFD860);
            c.drawRect(cx + g * 0.2f, cy + g * 0.2f, cx + g * 1.8f, cy + g * 1.8f, p);
        } else if (kind == ICON_WEATHER) {
            p.setColor(0xFFFFDF50);
            c.drawCircle(cx - s * 0.09f, cy - s * 0.09f, s * 0.12f, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx - s * 0.04f, cy + s * 0.06f, s * 0.11f, p);
            c.drawCircle(cx + s * 0.11f, cy + s * 0.08f, s * 0.095f, p);
            c.drawCircle(cx + s * 0.03f, cy - s * 0.01f, s * 0.11f, p);
        } else if (kind == ICON_SETTINGS) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.075f);
            c.drawCircle(cx, cy, s * 0.16f, p);
            p.setStyle(Paint.Style.FILL);
            for (int a = 0; a < 8; a++) {
                double ang = a * Math.PI / 4.0;
                float tx = cx + (float) Math.cos(ang) * s * 0.22f;
                float ty = cy + (float) Math.sin(ang) * s * 0.22f;
                c.drawCircle(tx, ty, s * 0.045f, p);
            }
        } else {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.055f);
            c.drawArc(new RectF(cx - s * 0.12f, cy - s * 0.22f, cx + s * 0.12f, cy), 180, 180, false, p);
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new RectF(cx - s * 0.17f, cy - s * 0.06f, cx + s * 0.17f, cy + s * 0.19f),
                            s * 0.05f, s * 0.05f, p);
        }
        return bmp;
    }
}
