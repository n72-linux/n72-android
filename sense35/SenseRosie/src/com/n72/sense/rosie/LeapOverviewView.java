package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Pinch-to-zoom Sense Leap overview showing thumbnails of all 5 home panels.
 */
public final class LeapOverviewView extends View {
    public interface Callback {
        void onLeapPagePicked(int pageIndex);
        void onLeapDismissed();
    }

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF[] mCardRects = new RectF[5];
    private final Rect mSrcRect = new Rect();
    private Bitmap[] mThumbs;
    private int mActivePage = 2;
    private Callback mCallback;

    public LeapOverviewView(Context context, Callback cb) {
        super(context);
        mCallback = cb;
        for (int i = 0; i < 5; i++) mCardRects[i] = new RectF();
    }

    public void show(Bitmap[] thumbs, int activePage) {
        recycleThumbs();
        mThumbs = thumbs;
        mActivePage = activePage;
        setVisibility(View.VISIBLE);
        invalidate();
    }

    public void hideAndRelease() {
        setVisibility(View.GONE);
        recycleThumbs();
    }

    private void recycleThumbs() {
        if (mThumbs == null) return;
        for (int i = 0; i < mThumbs.length; i++) {
            if (mThumbs[i] != null && !mThumbs[i].isRecycled()) {
                mThumbs[i].recycle();
            }
            mThumbs[i] = null;
        }
        mThumbs = null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float x = event.getX();
            float y = event.getY();
            for (int i = 0; i < 5; i++) {
                if (mCardRects[i].contains(x, y)) {
                    if (mCallback != null) mCallback.onLeapPagePicked(i);
                    return true;
                }
            }
            if (mCallback != null) mCallback.onLeapDismissed();
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawColor(0xD80A0D12);

        float d = getResources().getDisplayMetrics().density;
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(14f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        canvas.drawText("HTC Sense Leap", w * 0.5f, 24f * d, mTextPaint);

        // Layout: 2 top, 1 center-big or 2-row grid (2 + 3)
        float topY = 38f * d;
        float pad = 10f * d;
        float rowH = (h - topY - pad * 2.5f) * 0.48f;

        float w2 = (w - 3f * pad) * 0.5f;
        mCardRects[0].set(pad, topY, pad + w2, topY + rowH);
        mCardRects[1].set(pad * 2 + w2, topY, pad * 2 + w2 * 2, topY + rowH);

        float row2Y = topY + rowH + pad;
        float w3 = (w - 4f * pad) / 3f;
        mCardRects[2].set(pad, row2Y, pad + w3, row2Y + rowH);
        mCardRects[3].set(pad * 2 + w3, row2Y, pad * 2 + w3 * 2, row2Y + rowH);
        mCardRects[4].set(pad * 3 + w3 * 2, row2Y, pad * 3 + w3 * 3, row2Y + rowH);

        String[] names = { "Status", "Music", "Home", "Controls", "Apps" };
        for (int i = 0; i < 5; i++) {
            RectF r = mCardRects[i];
            mPaint.setColor(0xFF1A202A);
            canvas.drawRoundRect(r, 8f * d, 8f * d, mPaint);
            if (mThumbs != null && mThumbs[i] != null && !mThumbs[i].isRecycled()) {
                mSrcRect.set(0, 0, mThumbs[i].getWidth(), mThumbs[i].getHeight());
                canvas.drawBitmap(mThumbs[i], mSrcRect, r, mPaint);
            }
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(i == mActivePage ? 2.5f * d : 1.2f * d);
            mPaint.setColor(i == mActivePage ? 0xFF8BD818 : 0x66FFFFFF);
            canvas.drawRoundRect(r, 8f * d, 8f * d, mPaint);
            mPaint.setStyle(Paint.Style.FILL);

            mTextPaint.setTextSize(10.5f * d);
            mTextPaint.setColor(0xFFE0E6EE);
            canvas.drawText(names[i], r.centerX(), r.bottom - 6f * d, mTextPaint);
        }
    }
}
