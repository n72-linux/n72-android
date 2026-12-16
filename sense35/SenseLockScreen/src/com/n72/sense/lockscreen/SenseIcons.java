package com.n72.sense.lockscreen;

import java.util.Calendar;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * Free-form 3D skeuomorphic HTC Sense 3.5 icons (no uniform squircle boxes behind icons,
 * matching EVO 4G Sense Home aesthetic).
 */
public final class SenseIcons {
    public static final int ICON_MUSIC = 0;
    public static final int ICON_PHOTOS = 1;
    public static final int ICON_BROWSER = 2;
    public static final int ICON_CLOCK = 3;
    public static final int ICON_CALC = 4;     // Red-header Calendar / Carousel tear-off deck
    public static final int ICON_WEATHER = 5;
    public static final int ICON_SETTINGS = 6;
    public static final int ICON_LOCK = 7;

    private SenseIcons() {}

    public static Bitmap makeIcon(Context ctx, int kind, int sizePx) {
        int s = Math.max(36, sizePx);
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (kind == ICON_CLOCK)         drawClock(c, p, s);
        else if (kind == ICON_CALC)     drawCalendarDeck(c, p, s);
        else if (kind == ICON_BROWSER)  drawGlobe(c, p, s);
        else if (kind == ICON_PHOTOS)   drawPhotoStack(c, p, s);
        else if (kind == ICON_WEATHER)  drawSunCloud(c, p, s);
        else if (kind == ICON_MUSIC)    drawMusicVinyl(c, p, s);
        else if (kind == ICON_SETTINGS) drawGears(c, p, s);
        else                            drawPadlock(c, p, s);
        return bmp;
    }

    // 1) Classic HTC Clock: brushed metallic bezel + black dial + white hands + red needle
    private static void drawClock(Canvas c, Paint p, int s) {
        float cx = s * 0.5f, cy = s * 0.5f, outer = s * 0.43f;
        p.setColor(0x60000000);
        c.drawCircle(cx, cy + s * 0.03f, outer + 1f, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - outer, 0, cy + outer,
            new int[] { 0xFFECEFF2, 0xFF8C949E, 0xFF424850, 0xFFC8CED6 }, null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, outer, p);
        p.setShader(null);

        float dial = outer * 0.80f;
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - dial, 0, cy + dial, 0xFF282C34, 0xFF0A0C10, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, dial, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s * 0.025f));
        p.setColor(0xFF98A0AA);
        for (int i = 0; i < 12; i++) {
            double ang = i * Math.PI / 6.0;
            float r0 = dial * 0.72f, r1 = dial * 0.90f;
            c.drawLine(cx + (float) Math.cos(ang) * r0, cy + (float) Math.sin(ang) * r0,
                       cx + (float) Math.cos(ang) * r1, cy + (float) Math.sin(ang) * r1, p);
        }

        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFFFFFFFF);
        p.setStrokeWidth(s * 0.05f);
        c.drawLine(cx, cy, cx - dial * 0.42f, cy - dial * 0.25f, p);
        p.setStrokeWidth(s * 0.038f);
        c.drawLine(cx, cy, cx + dial * 0.55f, cy - dial * 0.36f, p);
        p.setColor(0xFFE03028);
        p.setStrokeWidth(s * 0.022f);
        c.drawLine(cx, cy, cx + dial * 0.16f, cy + dial * 0.62f, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(cx, cy, s * 0.042f, p);
    }

    // 2) Free-form tilted HTC Calendar / Carousel tear-off sheet (red glossy header + blue/white page)
    private static void drawCalendarDeck(Canvas c, Paint p, int s) {
        c.save();
        c.rotate(-4f, s * 0.5f, s * 0.5f);
        float l = s * 0.14f, t = s * 0.14f, r = s * 0.86f, b = s * 0.86f, cr = s * 0.08f;

        p.setColor(0x60000000);
        c.drawRoundRect(new RectF(l, t + s * 0.04f, r, b + s * 0.04f), cr, cr, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, t, 0, b, 0xFFFFFFFF, 0xFFD0D6DE, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(l, t, r, b), cr, cr, p);
        p.setShader(null);

        // Red glossy tear-off top header
        c.save();
        c.clipRect(l, t, r, t + s * 0.22f);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, t, 0, t + s * 0.22f, 0xFFEA3A2E, 0xFF98140C, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(l, t, r, t + s * 0.30f), cr, cr, p);
        p.setShader(null);
        c.restore();

        // Metal binder rings
        p.setColor(0xFFDCE2EA);
        c.drawRoundRect(new RectF(l + s * 0.12f, t - s * 0.05f, l + s * 0.20f, t + s * 0.10f), 2f, 2f, p);
        c.drawRoundRect(new RectF(r - s * 0.20f, t - s * 0.05f, r - s * 0.12f, t + s * 0.10f), 2f, 2f, p);

        // Crisp live day-of-month numeral matching tear-off Sense calendar aesthetic
        int day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
        p.setColor(0xFF1B5CA8);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(s * 0.36f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(String.valueOf(day), s * 0.50f, s * 0.61f - (fm.ascent + fm.descent) * 0.5f, p);
        c.restore();
    }

    // 3) Free-form 3D Earth globe (matches EVO 4G Internet icon)
    private static void drawGlobe(Canvas c, Paint p, int s) {
        float cx = s * 0.5f, cy = s * 0.5f, r = s * 0.41f;
        p.setColor(0x55000000);
        c.drawCircle(cx, cy + s * 0.04f, r, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(cx - r * 0.28f, cy - r * 0.28f, r * 1.4f,
            new int[] { 0xFF70D8FF, 0xFF1C7CE0, 0xFF0A3278 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);

        // Clipped emerald landmass silhouettes inside sphere
        Path clip = new Path();
        clip.addCircle(cx, cy, r - 1f, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - r, 0, cy + r, 0xFF8BE038, 0xFF287814, Shader.TileMode.CLAMP));
        c.drawOval(new RectF(cx - r * 0.72f, cy - r * 0.62f, cx + r * 0.04f, cy + r * 0.14f), p);
        c.drawOval(new RectF(cx - r * 0.15f, cy - r * 0.10f, cx + r * 0.78f, cy + r * 0.65f), p);
        c.drawOval(new RectF(cx - r * 0.45f, cy + r * 0.15f, cx + r * 0.08f, cy + r * 0.78f), p);
        p.setShader(null);

        // Specular atmosphere highlight top-left
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(cx - r * 0.35f, cy - r * 0.38f, r * 0.55f,
            0x78FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(cx - r * 0.28f, cy - r * 0.30f, r * 0.50f, p);
        p.setShader(null);
        c.restore();
    }

    // 4) Free-form overlapping white-bordered scenic Polaroids
    private static void drawPhotoStack(Canvas c, Paint p, int s) {
        c.save();
        c.rotate(8f, s * 0.5f, s * 0.5f);
        p.setColor(0x55000000);
        c.drawRoundRect(new RectF(s * 0.18f, s * 0.20f, s * 0.86f, s * 0.84f), s * 0.05f, s * 0.05f, p);
        p.setColor(0xFFD8DEE6);
        c.drawRoundRect(new RectF(s * 0.18f, s * 0.18f, s * 0.86f, s * 0.82f), s * 0.05f, s * 0.05f, p);
        c.restore();

        c.save();
        c.rotate(-7f, s * 0.5f, s * 0.5f);
        p.setColor(0x60000000);
        c.drawRoundRect(new RectF(s * 0.14f, s * 0.20f, s * 0.84f, s * 0.84f), s * 0.05f, s * 0.05f, p);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(new RectF(s * 0.14f, s * 0.17f, s * 0.84f, s * 0.81f), s * 0.05f, s * 0.05f, p);

        p.setShader(new LinearGradient(0, s * 0.22f, 0, s * 0.65f, 0xFF2CB4F8, 0xFF9EE8FF, Shader.TileMode.CLAMP));
        c.drawRect(s * 0.20f, s * 0.23f, s * 0.78f, s * 0.65f, p);
        p.setShader(null);
        p.setColor(0xFFFFD838);
        c.drawCircle(s * 0.64f, s * 0.34f, s * 0.07f, p);
        Path hill = new Path();
        hill.moveTo(s * 0.20f, s * 0.65f);
        hill.lineTo(s * 0.39f, s * 0.43f);
        hill.lineTo(s * 0.55f, s * 0.56f);
        hill.lineTo(s * 0.68f, s * 0.46f);
        hill.lineTo(s * 0.78f, s * 0.65f);
        hill.close();
        p.setColor(0xFF42A824);
        c.drawPath(hill, p);
        c.restore();
    }

    // 5) Free-form sunlit glowing sun + volumetric cloud
    private static void drawSunCloud(Canvas c, Paint p, int s) {
        float sx = s * 0.36f, sy = s * 0.36f, sr = s * 0.19f;
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(sx, sy, sr * 1.8f,
            0x88FFC828, 0x00FFC828, Shader.TileMode.CLAMP));
        c.drawCircle(sx, sy, sr * 1.8f, p);
        p.setShader(new RadialGradient(sx - sr * 0.2f, sy - sr * 0.2f, sr * 1.2f,
            new int[] { 0xFFFFFA9E, 0xFFFFCA28, 0xFFE67800 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawCircle(sx, sy, sr, p);
        p.setShader(null);

        float[][] puffs = {
            { 0.34f, 0.64f, 0.14f }, { 0.52f, 0.54f, 0.19f }, { 0.68f, 0.60f, 0.15f },
            { 0.76f, 0.66f, 0.11f }, { 0.52f, 0.67f, 0.16f },
        };
        for (int i = 0; i < puffs.length; i++) {
            float px = s * puffs[i][0], py = s * puffs[i][1], pr = s * puffs[i][2];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(px, py - pr * 0.18f, pr,
                new int[] { 0xFFFFFFFF, 0xFFF0F4F8, 0x00C4CED8 },
                new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(px, py, pr, p);
        }
        p.setShader(null);
    }

    // 6) Free-form metallic vinyl record + HTC dark-silver sleeve & glowing green note
    private static void drawMusicVinyl(Canvas c, Paint p, int s) {
        float vx = s * 0.62f, vy = s * 0.46f, vr = s * 0.28f;
        p.setColor(0x55000000);
        c.drawCircle(vx, vy + s * 0.03f, vr, p);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(vx - vr, vy - vr, vx + vr, vy + vr,
            new int[] { 0xFF3E444C, 0xFF14181E, 0xFF4A505A, 0xFF101318 }, null, Shader.TileMode.CLAMP));
        c.drawCircle(vx, vy, vr, p);
        p.setShader(null);
        p.setColor(0xFF7FB118);
        c.drawCircle(vx, vy, vr * 0.32f, p);
        p.setColor(0xFF14181E);
        c.drawCircle(vx, vy, vr * 0.10f, p);

        RectF slv = new RectF(s * 0.12f, s * 0.20f, s * 0.68f, s * 0.84f);
        p.setColor(0x60000000);
        c.drawRoundRect(new RectF(slv.left, slv.top + 2f, slv.right, slv.bottom + 3f), s * 0.06f, s * 0.06f, p);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, slv.top, 0, slv.bottom, 0xFF484E58, 0xFF181C22, Shader.TileMode.CLAMP));
        c.drawRoundRect(slv, s * 0.06f, s * 0.06f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(0x88DCE2EA);
        c.drawRoundRect(slv, s * 0.06f, s * 0.06f, p);
        p.setStyle(Paint.Style.FILL);

        // Glowing HTC green music note
        p.setColor(0xFF8BE220);
        c.drawCircle(s * 0.32f, s * 0.62f, s * 0.08f, p);
        c.drawCircle(s * 0.49f, s * 0.57f, s * 0.08f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.058f);
        c.drawLine(s * 0.38f, s * 0.61f, s * 0.38f, s * 0.37f, p);
        c.drawLine(s * 0.55f, s * 0.56f, s * 0.55f, s * 0.32f, p);
        p.setStrokeWidth(s * 0.075f);
        c.drawLine(s * 0.35f, s * 0.38f, s * 0.58f, s * 0.32f, p);
        p.setStyle(Paint.Style.FILL);
    }

    // 7) Free-form interlocking machined silver gears
    private static void drawGears(Canvas c, Paint p, int s) {
        drawOneGear(c, p, s * 0.43f, s * 0.56f, s * 0.28f, 8, 0xFFE2E6EC, 0xFF68707A);
        drawOneGear(c, p, s * 0.68f, s * 0.32f, s * 0.19f, 6, 0xFFC2C8D0, 0xFF4C525C);
    }

    private static void drawOneGear(Canvas c, Paint p, float cx, float cy, float r, int teeth, int topCol, int botCol) {
        p.setShader(null);
        p.setColor(0x55000000);
        c.drawCircle(cx, cy + 2f, r * 0.85f, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, cy - r, 0, cy + r, topCol, botCol, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 0.72f, p);
        for (int i = 0; i < teeth; i++) {
            double ang = (2.0 * Math.PI * i) / teeth;
            c.drawCircle(cx + (float) Math.cos(ang) * r * 0.78f,
                         cy + (float) Math.sin(ang) * r * 0.78f, r * 0.21f, p);
        }
        p.setShader(null);
        p.setColor(0xFF282E36);
        c.drawCircle(cx, cy, r * 0.30f, p);
    }

    // 8) Free-form 3D brushed-chrome padlock
    private static void drawPadlock(Canvas c, Paint p, int s) {
        float cx = s * 0.5f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.088f);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(cx - s * 0.2f, 0, cx + s * 0.2f, 0,
            0xFFD8DEE6, 0xFF707884, Shader.TileMode.CLAMP));
        c.drawArc(new RectF(cx - s * 0.18f, s * 0.14f, cx + s * 0.18f, s * 0.52f), 180f, 180f, false, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);

        RectF body = new RectF(s * 0.22f, s * 0.38f, s * 0.78f, s * 0.86f);
        p.setColor(0x60000000);
        c.drawRoundRect(new RectF(body.left, body.top + 2f, body.right, body.bottom + 3f), s * 0.09f, s * 0.09f, p);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, body.top, 0, body.bottom,
            new int[] { 0xFF565E6A, 0xFF282D34, 0xFF14181E }, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(body, s * 0.09f, s * 0.09f, p);
        p.setShader(null);
        p.setColor(0xFF8BE220);
        c.drawCircle(cx, s * 0.60f, s * 0.075f, p);
        c.drawRect(cx - s * 0.028f, s * 0.60f, cx + s * 0.028f, s * 0.72f, p);
    }
}
