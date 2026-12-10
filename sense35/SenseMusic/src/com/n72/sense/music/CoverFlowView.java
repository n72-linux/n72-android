package com.n72.sense.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;

import java.util.List;

/**
 * Perspective 3D Cover-Flow album art carousel for HTC Sense 3.5 Music.
 */
public final class CoverFlowView extends View {
    public interface Listener {
        void onCoverSelected(int index);
        void onCoverClicked(int index);
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Camera mCamera = new Camera();
    private final Matrix mMatrix = new Matrix();
    private final Handler mHandler = new Handler();
    private final Listener mListener;

    private List<MusicActivity.Track> mTracks;
    private float mOffset = 0f; // continuous index
    private float mVel = 0f;
    private boolean mDragging = false;
    private float mDownX, mLastX;
    private VelocityTracker mTracker;
    private Bitmap mStageBmp;
    private int mStageW = 0, mStageH = 0;

    private final Runnable mAnim = new Runnable() {
        @Override public void run() {
            if (mDragging) return;
            int max = mTracks != null && mTracks.size() > 0 ? mTracks.size() - 1 : 0;
            mOffset += mVel * 0.016f;
            mVel *= 0.88f;
            if (mOffset < 0f) { mOffset *= 0.7f; mVel = 0f; }
            if (mOffset > max) { mOffset = max + (mOffset - max) * 0.7f; mVel = 0f; }

            if (Math.abs(mVel) < 0.25f) {
                float target = Math.max(0, Math.min(max, Math.round(mOffset)));
                float diff = target - mOffset;
                mOffset += diff * 0.28f;
                if (Math.abs(diff) < 0.01f) {
                    mOffset = target;
                    invalidate();
                    if (mListener != null) mListener.onCoverSelected((int) target);
                    return;
                }
            }
            invalidate();
            mHandler.postDelayed(this, 16L);
        }
    };

    public CoverFlowView(Context context, Listener listener) {
        super(context);
        mListener = listener;
    }

    public void setTracks(List<MusicActivity.Track> tracks) {
        mTracks = tracks;
        mOffset = 0f;
        invalidate();
    }

    public void setSelectedIndex(int idx) {
        if (mTracks == null || mTracks.isEmpty()) return;
        mOffset = Math.max(0, Math.min(mTracks.size() - 1, idx));
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mHandler.removeCallbacks(mAnim);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (mTracks == null || mTracks.isEmpty()) return true;
        if (mTracker == null) mTracker = VelocityTracker.obtain();
        mTracker.addMovement(ev);

        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mHandler.removeCallbacks(mAnim);
            mDragging = true;
            mVel = 0f;
            mDownX = ev.getX();
            mLastX = mDownX;
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - mLastX;
            mLastX = ev.getX();
            mOffset -= dx / Math.max(120f, getWidth() * 0.42f);
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mDragging = false;
            mTracker.computeCurrentVelocity(1000);
            float vx = mTracker.getXVelocity();
            mTracker.recycle();
            mTracker = null;
            if (Math.abs(ev.getX() - mDownX) < 10f && Math.abs(vx) < 120f) {
                int cur = Math.max(0, Math.min(mTracks.size() - 1, Math.round(mOffset)));
                if (mListener != null) mListener.onCoverClicked(cur);
            } else {
                mVel = -(vx / Math.max(120f, getWidth() * 0.42f));
                mHandler.post(mAnim);
            }
            return true;
        }
        return true;
    }

    private void ensureStageBitmap(int w, int h) {
        if (mStageBmp != null && !mStageBmp.isRecycled() && mStageW == w && mStageH == h) return;
        if (mStageBmp != null) mStageBmp.recycle();
        mStageW = w;
        mStageH = h;
        mStageBmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(mStageBmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, 0, 0, h,
            new int[] { 0xFF181D26, 0xFF0A0D12, 0xFF050709 },
            null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new android.graphics.RadialGradient(w * 0.5f, h * 0.72f, w * 0.48f,
            0x44687484, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.45f, w, h, p);
        p.setShader(null);
        p.setColor(0x28A8B4C4);
        c.drawRect(0, h * 0.69f, w, h * 0.69f + 1f, p);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Cached dark reflective Sense stage + center floor spotlight
        ensureStageBitmap(w, h);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mStageBmp, 0f, 0f, mPaint);

        if (mTracks == null || mTracks.isEmpty()) {
            mTextPaint.setColor(0xFF9AA4B0);
            mTextPaint.setTextAlign(Paint.Align.CENTER);
            mTextPaint.setTextSize(14f * getResources().getDisplayMetrics().density);
            canvas.drawText("Drop audio in /sdcard/Music", w * 0.5f, h * 0.5f, mTextPaint);
            return;
        }

        int centerIdx = Math.max(0, Math.min(mTracks.size() - 1, Math.round(mOffset)));
        // Draw back-to-front so center cover sits on top
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < mTracks.size(); i++) {
                float delta = i - mOffset;
                if (Math.abs(delta) > 3.2f) continue;
                boolean isCenter = (i == centerIdx);
                if ((pass == 0 && isCenter) || (pass == 1 && !isCenter)) continue;
                drawCoverCard(canvas, w, h, mTracks.get(i), i, delta);
            }
        }
    }

    private void drawCoverCard(Canvas canvas, int w, int h, MusicActivity.Track tr, int idx, float delta) {
        float d = getResources().getDisplayMetrics().density;
        float size = Math.min(w * 0.52f, h * 0.62f);
        float cx = w * 0.5f + delta * (size * 0.58f);
        float cy = h * 0.43f;
        float absD = Math.min(1.5f, Math.abs(delta));
        float rotY = Math.max(-52f, Math.min(52f, -delta * 46f));
        float scale = 1.0f - absD * 0.22f;

        Bitmap art = ensureCoverBitmap(tr, idx, (int) size);

        canvas.save();
        mCamera.save();
        mCamera.translate(0f, 0f, absD * 75f);
        mCamera.rotateY(rotY);
        mCamera.getMatrix(mMatrix);
        mCamera.restore();
        mMatrix.preScale(scale, scale);
        mMatrix.preTranslate(-size * 0.5f, -size * 0.5f);
        mMatrix.postTranslate(cx, cy);
        canvas.concat(mMatrix);

        // Cover art
        mPaint.setAlpha((int) (255 * Math.max(0.45f, 1.0f - absD * 0.35f)));
        canvas.drawBitmap(art, 0f, 0f, mPaint);

        // Snug reflection right below bottom edge of cover art
        canvas.save();
        canvas.translate(0f, size * 1.38f);
        canvas.scale(1f, -0.35f);
        mPaint.setAlpha((int) (64 * Math.max(0.3f, 1.0f - absD * 0.4f)));
        canvas.drawBitmap(art, 0f, 0f, mPaint);
        canvas.restore();

        mPaint.setAlpha(255);
        canvas.restore();
    }

    private Bitmap ensureCoverBitmap(MusicActivity.Track tr, int idx, int px) {
        if (tr.cachedArt != null && !tr.cachedArt.isRecycled()) return tr.cachedArt;
        int s = Math.max(96, px);
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int[][] pals = {
            { 0xFF78C814, 0xFF285804 },
            { 0xFF3E8CF0, 0xFF14346C },
            { 0xFFE87E1E, 0xFF722408 },
            { 0xFF9C54E0, 0xFF3A1464 },
        };
        int[] pal = pals[idx % pals.length];
        p.setShader(new LinearGradient(0, 0, s, s, pal[0], pal[1], Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(0, 0, s, s), s * 0.06f, s * 0.06f, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f);
        p.setColor(0x66FFFFFF);
        c.drawRoundRect(new RectF(1, 1, s - 1, s - 1), s * 0.06f, s * 0.06f, p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(0xEEFFFFFF);
        c.drawCircle(s * 0.5f, s * 0.44f, s * 0.18f, p);
        p.setColor(pal[1]);
        c.drawCircle(s * 0.5f, s * 0.44f, s * 0.055f, p);

        p.setColor(0xFFFFFFFF);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(s * 0.10f);
        String label = tr.album != null && tr.album.length() > 0 ? tr.album : tr.title;
        if (label.length() > 14) label = label.substring(0, 14);
        c.drawText(label, s * 0.5f, s * 0.80f, p);
        tr.cachedArt = bmp;
        return bmp;
    }
}
