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
 * HTC Sense 3.5 Rosie curved dock matched to Pico HVGA RE (`rosie_navbar.png` 320x48 / 56dp control bar):
 * - Two-tone curved arch: #33F8FCF8 top specular rim, #FF888888->#FF686868 upper glass band,
 *   crisp curved step into #FF383838->#FF101018 dark charcoal base, pre-cached for ARMv6 speed.
 * - Left: All Apps orb | Center: Curved Music pill | Right: Personalize orb (#FF7FB118 press glow).
 */
public final class RosieDockView extends View {
    public interface Listener {
        void onAppsClicked();
        void onCenterClicked();
        void onPersonalizeClicked();
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private Listener mListener;
    private int mPressedZone = -1; // 0=apps, 1=center, 2=personalize

    private Bitmap mDockBg;
    private int mDockW = 0, mDockH = 0;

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
        if (x < w * 0.26f) return 0;
        if (x > w * 0.74f) return 2;
        return 1;
    }

    private Bitmap ensureDockBg(int w, int h, float d) {
        if (mDockBg != null && !mDockBg.isRecycled() && mDockW == w && mDockH == h) {
            return mDockBg;
        }
        if (mDockBg != null) mDockBg.recycle();
        mDockW = w;
        mDockH = h;

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // Two-tone curved arch closely matching rosie_navbar.png
        float sideY = h * 0.36f;
        float peakCtrlY = -h * 0.16f;
        float splitSideY = h * 0.66f;
        float splitCtrlY = h * 0.24f;

        Path arch = new Path();
        arch.moveTo(0, sideY);
        arch.quadTo(w * 0.5f, peakCtrlY, w, sideY);
        arch.lineTo(w, h);
        arch.lineTo(0, h);
        arch.close();

        Path lowerBand = new Path();
        lowerBand.moveTo(0, splitSideY);
        lowerBand.quadTo(w * 0.5f, splitCtrlY, w, splitSideY);
        lowerBand.lineTo(w, h);
        lowerBand.lineTo(0, h);
        lowerBand.close();

        Path rim = new Path();
        rim.moveTo(0, sideY);
        rim.quadTo(w * 0.5f, peakCtrlY, w, sideY);

        // Soft drop halo above dock arch
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5f * d);
        p.setColor(0x44000000);
        c.drawPath(rim, p);

        // Upper translucent glass band (#888888 -> #686868)
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, 0, 0, h * 0.65f,
            0xE8888888, 0xE8686868, Shader.TileMode.CLAMP));
        c.drawPath(arch, p);
        p.setShader(null);

        // Lower dark charcoal body (#383838 -> #101018)
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, h * 0.40f, 0, h,
            0xF0383838, 0xFA101018, Shader.TileMode.CLAMP));
        c.drawPath(lowerBand, p);
        p.setShader(null);

        // Specular highlight along outer arch rim (#33F8FCF8 -> bright center)
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 1.8f * d));
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, 0, w, 0,
            new int[] { 0x55F8FCF8, 0xD8FFFFFF, 0x55F8FCF8 },
            new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
        c.drawPath(rim, p);
        p.setShader(null);

        mDockBg = bmp;
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        Bitmap bg = ensureDockBg(w, h, d);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(bg, 0f, 0f, mPaint);

        // Left & right round dark-chrome wells (Apps & Personalize)
        float orbR = Math.min(18f * d, h * 0.31f);
        float orbY = h * 0.62f;
        drawOrbButton(canvas, w * 0.135f, orbY, orbR, mPressedZone == 0, true, d);
        drawOrbButton(canvas, w * 0.865f, orbY, orbR, mPressedZone == 2, false, d);

        // Center glossy metallic pill ("Music")
        float pillW = Math.min(152f * d, w * 0.47f);
        float pillH = Math.min(35f * d, h * 0.62f);
        float px = (w - pillW) * 0.5f;
        float py = h * 0.28f;
        mRect.set(px, py, px + pillW, py + pillH);

        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFF0A0C0F);
        canvas.drawRoundRect(new RectF(px - 1.5f * d, py - 1f * d, px + pillW + 1.5f * d, py + pillH + 2f * d),
            pillH * 0.5f, pillH * 0.5f, mPaint);

        mPaint.setColor(0xFFFFFFFF);
        if (mPressedZone == 1) {
            mPaint.setShader(new LinearGradient(0, py, 0, py + pillH,
                new int[] { 0xFF9FE628, 0xFF7FB118, 0xFF4B7A00 },
                null, Shader.TileMode.CLAMP));
        } else {
            mPaint.setShader(new LinearGradient(0, py, 0, py + pillH,
                new int[] { 0xFF78808C, 0xFF424852, 0xFF1E2228, 0xFF343A42 },
                new float[] { 0f, 0.46f, 0.52f, 1f }, Shader.TileMode.CLAMP));
        }
        canvas.drawRoundRect(mRect, pillH * 0.5f, pillH * 0.5f, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.1f * d));
        mPaint.setColor(mPressedZone == 1 ? 0xFFD0F7A7 : 0xCCDDE4EC);
        canvas.drawRoundRect(mRect, pillH * 0.5f, pillH * 0.5f, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Music note glyph + "Music"
        float noteX = px + pillW * 0.29f;
        float noteY = py + pillH * 0.55f;
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawCircle(noteX - 3.5f * d, noteY + 2f * d, 3.1f * d, mPaint);
        canvas.drawRect(noteX - 1.2f * d, noteY - 8.2f * d, noteX + 0.8f * d, noteY + 2f * d, mPaint);
        canvas.drawRect(noteX - 1.2f * d, noteY - 8.2f * d, noteX + 6.4f * d, noteY - 5.2f * d, mPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextSize(13.5f * d);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float textY = py + pillH * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        mTextPaint.setColor(0xFF000000);
        canvas.drawText("Music", px + pillW * 0.57f, textY - 1f, mTextPaint);
        mTextPaint.setColor(0xFFFFFFFF);
        canvas.drawText("Music", px + pillW * 0.57f, textY, mTextPaint);
    }

    private void drawOrbButton(Canvas canvas, float cx, float cy, float r, boolean pressed, boolean isApps, float d) {
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFF0A0C10);
        canvas.drawCircle(cx, cy + 1f * d, r + 1.5f * d, mPaint);

        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, cy - r, 0, cy + r,
            pressed ? new int[] { 0xFF9FE628, 0xFF7FB118, 0xFF4B7A00 }
                    : new int[] { 0xFF68707C, 0xFF282E36, 0xFF14181E },
            null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.1f * d));
        mPaint.setColor(pressed ? 0xFFD0F7A7 : 0xB8DCE2EA);
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        mPaint.setColor(0xFFF6F9FC);
        if (isApps) {
            float sz = r * 0.23f;
            float gap = r * 0.14f;
            for (int row = 0; row < 2; row++) {
                for (int col = 0; col < 2; col++) {
                    float bx = cx - sz - gap * 0.5f + col * (sz + gap);
                    float by = cy - sz - gap * 0.5f + row * (sz + gap);
                    canvas.drawRoundRect(new RectF(bx, by, bx + sz, by + sz), 1.5f * d, 1.5f * d, mPaint);
                }
            }
        } else {
            canvas.drawCircle(cx, cy - r * 0.04f, r * 0.35f, mPaint);
            mPaint.setColor(0xFF282E36);
            canvas.drawCircle(cx + r * 0.14f, cy + r * 0.12f, r * 0.11f, mPaint);
            mPaint.setColor(0xFF7FB118);
            canvas.drawCircle(cx - r * 0.14f, cy - r * 0.12f, r * 0.10f, mPaint);
        }
    }
}
