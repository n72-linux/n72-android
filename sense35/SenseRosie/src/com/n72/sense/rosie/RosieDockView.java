package com.n72.sense.rosie;

import android.content.Context;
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
 * Iconic curved metallic HTC Sense 3.5 Rosie dock:
 * Left circle = Apps (^), Center wide curved pill = Music, Right circle = Personalize (+).
 */
public final class RosieDockView extends View {
    public interface Listener {
        void onAppsClicked();
        void onCenterClicked();
        void onPersonalizeClicked();
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mDockPath = new Path();
    private final Path mRimPath = new Path();
    private final RectF mRect = new RectF();

    private Listener mListener;
    private int mPressedZone = -1; // 0=left, 1=center, 2=right

    public RosieDockView(Context context) {
        super(context);
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        int w = getWidth();
        int zone = (x < w * 0.26f) ? 0 : (x > w * 0.74f ? 2 : 1);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mPressedZone = zone;
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (mPressedZone != zone) {
                mPressedZone = -1;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP) {
            int hit = mPressedZone;
            mPressedZone = -1;
            invalidate();
            if (hit == zone && mListener != null) {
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

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float sideY = h * 0.28f;
        float crestY = h * 0.05f;

        // Curved Rosie dock silhouette
        mDockPath.reset();
        mDockPath.moveTo(0, sideY);
        mDockPath.quadTo(w * 0.5f, -h * 0.09f, w, sideY);
        mDockPath.lineTo(w, h);
        mDockPath.lineTo(0, h);
        mDockPath.close();

        // Dark outer shadow above arch
        mRimPath.reset();
        mRimPath.moveTo(0, sideY);
        mRimPath.quadTo(w * 0.5f, -h * 0.09f, w, sideY);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(4f * d);
        mPaint.setColor(0x66000000);
        canvas.drawPath(mRimPath, mPaint);

        // Brushed metallic dock body
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(new LinearGradient(0, crestY, 0, h,
            new int[] { 0xFF4C535E, 0xFF282D35, 0xFF15181D },
            new float[] { 0.0f, 0.45f, 1.0f }, Shader.TileMode.CLAMP));
        canvas.drawPath(mDockPath, mPaint);
        mPaint.setShader(null);

        // Bright chrome rim highlight along top curve
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.5f * d);
        mPaint.setColor(0xAAFFFFFF);
        canvas.drawPath(mRimPath, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Left & Right circular recessed wells
        float btnR = Math.min(20f * d, h * 0.36f);
        float leftCx = w * 0.135f;
        float rightCx = w * 0.865f;
        float sideBtnCy = h * 0.62f;

        drawCircleButton(canvas, leftCx, sideBtnCy, btnR, mPressedZone == 0, d);
        drawCircleButton(canvas, rightCx, sideBtnCy, btnR, mPressedZone == 2, d);

        // Left icon: Sense Apps triangle inside ring
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.8f * d);
        mPaint.setColor(0xFFE6ECF2);
        canvas.drawCircle(leftCx, sideBtnCy, 8.5f * d, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
        Path tri = new Path();
        tri.moveTo(leftCx, sideBtnCy - 4.2f * d);
        tri.lineTo(leftCx - 4.2f * d, sideBtnCy + 3.0f * d);
        tri.lineTo(leftCx + 4.2f * d, sideBtnCy + 3.0f * d);
        tri.close();
        canvas.drawPath(tri, mPaint);

        // Right icon: '+' Personalize
        mPaint.setColor(0xFFE6ECF2);
        float pArm = 6.5f * d;
        float pThick = 2.4f * d;
        canvas.drawRect(rightCx - pArm, sideBtnCy - pThick * 0.5f,
                        rightCx + pArm, sideBtnCy + pThick * 0.5f, mPaint);
        canvas.drawRect(rightCx - pThick * 0.5f, sideBtnCy - pArm,
                        rightCx + pThick * 0.5f, sideBtnCy + pArm, mPaint);

        // Center curved pill button ("Music")
        float pillL = w * 0.275f;
        float pillR = w * 0.725f;
        float pillT = h * 0.22f;
        float pillB = h * 0.88f;
        mRect.set(pillL, pillT, pillR, pillB);
        int[] pillColors = (mPressedZone == 1)
            ? new int[] { 0xFF8BD818, 0xFF5C9600, 0xFF3E6800 }
            : new int[] { 0xFF565E6B, 0xFF30353E, 0xFF1B1E24 };
        mPaint.setShader(new LinearGradient(0, pillT, 0, pillB, pillColors,
            new float[] { 0.0f, 0.52f, 1.0f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, 14f * d, 14f * d, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.2f * d);
        mPaint.setColor(mPressedZone == 1 ? 0xFFA8F030 : 0x66FFFFFF);
        canvas.drawRoundRect(mRect, 14f * d, 14f * d, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Musical note glyph + "Music" label inside center pill
        float noteCx = w * 0.405f;
        float noteCy = (pillT + pillB) * 0.5f;
        mPaint.setColor(0xFFF2F6FA);
        canvas.drawCircle(noteCx - 3f * d, noteCy + 4.5f * d, 3.2f * d, mPaint);
        canvas.drawCircle(noteCx + 5f * d, noteCy + 3.2f * d, 3.2f * d, mPaint);
        canvas.drawRect(noteCx - 1.5f * d, noteCy - 7f * d, noteCx + 0.3f * d, noteCy + 4.5f * d, mPaint);
        canvas.drawRect(noteCx + 6.5f * d, noteCy - 8.5f * d, noteCx + 8.3f * d, noteCy + 3.2f * d, mPaint);
        canvas.drawRect(noteCx - 1.5f * d, noteCy - 8.5f * d, noteCx + 8.3f * d, noteCy - 5.2f * d, mPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextSize(14.5f * d);
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        mTextPaint.setColor(0xFFF5F8FC);
        canvas.drawText("Music", w * 0.46f, noteCy + 5f * d, mTextPaint);
    }

    private void drawCircleButton(Canvas canvas, float cx, float cy, float r, boolean pressed, float d) {
        int[] cols = pressed
            ? new int[] { 0xFF8BD818, 0xFF4C7D00 }
            : new int[] { 0xFF4E5560, 0xFF1E2228 };
        mPaint.setShader(new LinearGradient(0, cy - r, 0, cy + r, cols, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1.2f * d);
        mPaint.setColor(pressed ? 0xFFA8F030 : 0x55FFFFFF);
        canvas.drawCircle(cx, cy, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }
}
