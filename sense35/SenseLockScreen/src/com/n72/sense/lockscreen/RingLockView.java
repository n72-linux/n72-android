package com.n72.sense.lockscreen;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Clean-room HTC Sense 3.5 drag-ring lockscreen, laid out from the stock Pico
 * HtcLockScreen mdpi metrics (time_status.xml, lockscreen_shortcut1..4.xml,
 * unlock_ring_area.xml, values-mdpi-v4/dimens.xml):
 * - time_status: 14sp carrier line (marginTop 35px), 48sp white time (marginTop -17px),
 *   20sp AM/PM, 14sp date (marginTop -11px), all centred with a 1px black shadow.
 * - 4 shortcuts (60x74 items at x = 11/91/170/250, arc y = 341/334/334/341): 46px app
 *   icon (same artwork as Home) in a 54x56 panel that only shows while touched,
 *   14sp label below (marginTop -4px). Lifted 10px so labels clear the ring.
 * - lockscreen_navbar tray at y=424: dark rim arc, #B0B0B0 lip, #8D8D8D->#676767 glass
 *   band, hard step to #1F1F1F->#101010 base (all ~70% alpha), measured per column.
 * - Brushed SweepGradient ring resting on the tray; unlock when lifted 110px
 *   (lockscreen_unlock_up_gap) or when a shortcut is dropped within 52px
 *   (lockscreen_unlockring_radius); HTC green armed state.
 * All artwork is cached; onDraw only blits bitmaps (allocation-free). The clock is
 * re-rendered from the 1s tick only when the minute changes.
 */
public final class RingLockView extends View {
    public interface Callback {
        void onUnlock(int shortcutIndex); // -1 = Home, 0..3 = shortcut
    }

    private static final String[] SHORTCUT_LABELS = { "Music", "Photos", "Browser", "Settings" };
    private static final int[] SHORTCUT_ICONS = {
        SenseIcons.ICON_MUSIC, SenseIcons.ICON_PHOTOS, SenseIcons.ICON_BROWSER, SenseIcons.ICON_SETTINGS
    };
    // Stock item origins (screen px, 480-tall keyguard) and the 10px lift
    private static final float[] ITEM_X = { 11f, 91f, 170f, 250f };
    private static final float[] ITEM_Y = { 341f, 334f, 334f, 341f };
    private static final float ITEM_LIFT = 10f;
    private static final float ITEM_W = 60f;
    private static final float ITEM_H = 74f;
    private static final float TRAY_TOP = 424f;
    private static final float RING_OUTER = 66f;
    private static final float RING_BAND = 20f;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Handler mHandler = new Handler();
    private final Callback mCallback;

    private float mRingX, mRingY;
    private float mRestRingX, mRestRingY;
    private final float[] mItemLeft = new float[4];
    private final float[] mItemTop = new float[4];
    private float mOffY; // stock screen y -> view y

    private int mDragMode = 0; // 0=none, 1=ring, 2=shortcut
    private int mDragShortcut = -1;
    private float mDragDX, mDragDY; // touch offset inside dragged item
    private float mDragX, mDragY;
    private boolean mTargetArmed = false;

    private Bitmap mBgBitmap;
    private Bitmap mRingRestBmp;
    private Bitmap mRingArmedBmp;
    private Bitmap mPanelBmp;
    private final Bitmap[] mItemBmps = new Bitmap[4];
    private int mBgW = 0, mBgH = 0;

    private Bitmap mTimeBmp;
    private int mTimeW = 0;
    private String mTimeKey = "";
    private final StringBuilder mKeyBuf = new StringBuilder(48);
    private final Calendar mCal = Calendar.getInstance();
    private final SimpleDateFormat mDateFmt = new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault());

    private final Runnable mClockTick = new Runnable() {
        @Override public void run() {
            if (refreshTimeKey()) {
                renderTimeBitmap();
                invalidate();
            }
            mHandler.postDelayed(this, 1000L);
        }
    };

    private final Runnable mSpringStep = new Runnable() {
        @Override public void run() {
            boolean moving = false;
            if (mDragMode == 0) {
                float dx = mRestRingX - mRingX;
                float dy = mRestRingY - mRingY;
                if (Math.abs(dx) > 0.8f || Math.abs(dy) > 0.8f) {
                    mRingX += dx * 0.28f;
                    mRingY += dy * 0.28f;
                    moving = true;
                } else {
                    mRingX = mRestRingX;
                    mRingY = mRestRingY;
                }
            }
            invalidate();
            if (moving) mHandler.postDelayed(this, 16L);
        }
    };

    public RingLockView(Context context, Callback cb) {
        super(context);
        mCallback = cb;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mHandler.postDelayed(mClockTick, 1000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mHandler.removeCallbacks(mClockTick);
        mHandler.removeCallbacks(mSpringStep);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float d = getResources().getDisplayMetrics().density;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        // Stock coordinates are for a full 480px keyguard; we sit under the status bar.
        mOffY = Math.max(0, screenH - h);

        float sx = w / (320f * d);
        mRestRingX = w * 0.5f;
        mRestRingY = h - 20f * d;
        mRingX = mRestRingX;
        mRingY = mRestRingY;
        for (int i = 0; i < 4; i++) {
            mItemLeft[i] = ITEM_X[i] * d * sx;
            mItemTop[i] = (ITEM_Y[i] - ITEM_LIFT) * d - mOffY;
        }
        refreshTimeKey();
        renderTimeBitmap();
    }

    // ---------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float d = getResources().getDisplayMetrics().density;
        float x = ev.getX();
        float y = ev.getY();
        int action = ev.getAction() & MotionEvent.ACTION_MASK;

        if (action == MotionEvent.ACTION_DOWN) {
            mHandler.removeCallbacks(mSpringStep);
            mTargetArmed = false;
            if (dist(x, y, mRestRingX, mRestRingY) <= (RING_OUTER + 15f) * d) {
                // lockscreen_enlarge_ring_touch_area = 15px
                mDragMode = 1;
                mRingX = mRestRingX;
                mRingY = mRestRingY;
                mDragDY = y - mRestRingY;
                mDragDX = x - mRestRingX;
                invalidate();
                return true;
            }
            for (int i = 0; i < 4; i++) {
                if (x >= mItemLeft[i] && x <= mItemLeft[i] + ITEM_W * d
                        && y >= mItemTop[i] && y <= mItemTop[i] + ITEM_H * d) {
                    mDragMode = 2;
                    mDragShortcut = i;
                    mDragDX = x - mItemLeft[i];
                    mDragDY = y - mItemTop[i];
                    mDragX = mItemLeft[i];
                    mDragY = mItemTop[i];
                    invalidate();
                    return true;
                }
            }
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (mDragMode == 1) {
                mRingX = x - mDragDX;
                mRingY = Math.min(mRestRingY, y - mDragDY);
                mTargetArmed = (mRestRingY - mRingY) >= 110f * d;
                invalidate();
            } else if (mDragMode == 2) {
                mDragX = x - mDragDX;
                mDragY = y - mDragDY;
                float iconCx = mDragX + ITEM_W * 0.5f * d;
                float iconCy = mDragY + 28f * d;
                // RingMoveRate: ring leans toward an approaching shortcut
                float near = dist(iconCx, iconCy, mRestRingX, mRestRingY);
                float pull = Math.max(0f, Math.min(1f, 1f - (near - 52f * d) / (120f * d)));
                mRingX = mRestRingX + (iconCx - mRestRingX) * 0.18f * pull;
                mRingY = mRestRingY + (iconCy - mRestRingY) * 0.18f * pull;
                mTargetArmed = near < 52f * d;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean armed = mTargetArmed && action == MotionEvent.ACTION_UP;
            int mode = mDragMode;
            int sc = mDragShortcut;
            mDragMode = 0;
            mDragShortcut = -1;
            mTargetArmed = false;
            if (armed && mCallback != null) {
                mCallback.onUnlock(mode == 2 ? sc : -1);
                return true;
            }
            mHandler.post(mSpringStep);
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    // ---------------------------------------------------------------- draw

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        ensureArtwork(w, h, d);

        mPaint.setShader(null);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mBgBitmap, 0f, 0f, mPaint);
        if (mTimeBmp != null) canvas.drawBitmap(mTimeBmp, 0f, 0f, mPaint);

        // Resting shortcuts (the dragged one is drawn last, above the ring)
        for (int i = 0; i < 4; i++) {
            if (mDragMode == 2 && mDragShortcut == i) continue;
            canvas.drawBitmap(mItemBmps[i], mItemLeft[i], mItemTop[i], mPaint);
        }

        Bitmap ringBmp = mTargetArmed ? mRingArmedBmp : mRingRestBmp;
        canvas.drawBitmap(ringBmp, mRingX - ringBmp.getWidth() * 0.5f,
                mRingY - ringBmp.getHeight() * 0.5f, mPaint);

        if (mDragMode == 2 && mDragShortcut >= 0) {
            // lockscreen_shortcuts_panel (54x56) shows behind the icon while dragged
            float pl = mDragX + (ITEM_W - 54f) * 0.5f * d;
            canvas.drawBitmap(mPanelBmp, pl, mDragY, mPaint);
            canvas.drawBitmap(mItemBmps[mDragShortcut], mDragX, mDragY, mPaint);
        }
    }

    private void ensureArtwork(int w, int h, float d) {
        if (mBgBitmap != null && !mBgBitmap.isRecycled() && mBgW == w && mBgH == h) return;
        if (mBgBitmap != null) mBgBitmap.recycle();
        mBgW = w;
        mBgH = h;
        mBgBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        renderBackdrop(new Canvas(mBgBitmap), w, h, d);

        if (mRingRestBmp != null) mRingRestBmp.recycle();
        if (mRingArmedBmp != null) mRingArmedBmp.recycle();
        mRingRestBmp = renderRing(d, false);
        mRingArmedBmp = renderRing(d, true);

        if (mPanelBmp != null) mPanelBmp.recycle();
        mPanelBmp = renderPanel(d);

        for (int i = 0; i < 4; i++) {
            if (mItemBmps[i] != null) mItemBmps[i].recycle();
            mItemBmps[i] = renderItem(i, d);
        }
    }

    private void renderBackdrop(Canvas c, int w, int h, float d) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h * 0.78f,
            new int[] { 0xFF061E98, 0xFF0E42D8, 0xFF148C78, 0xFFE68C14, 0xFFD45210 },
            new float[] { 0f, 0.34f, 0.56f, 0.82f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.14f, h * 0.80f, w * 0.58f,
            0xA0082498, 0x00082498, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.80f, h * 0.24f, w * 0.45f,
            0x9080E020, 0x0080E020, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.86f, h * 0.78f, w * 0.46f,
            0xB0F07010, 0x00F07010, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.56f, h * 0.74f, Math.min(w, h) * 0.38f,
            0x88E03C78, 0x00E03C78, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        float minDim = Math.min(w, h);
        float[][] discs = {
            { 0.16f, 0.24f, 0.22f, 0x3860A8FF },
            { 0.72f, 0.28f, 0.22f, 0x40FFC860 },
            { 0.34f, 0.54f, 0.18f, 0x3460E8C8 },
            { 0.64f, 0.60f, 0.17f, 0x3CFFA870 },
            { 0.46f, 0.74f, 0.14f, 0x34FF78D0 },
        };
        for (int i = 0; i < discs.length; i++) {
            float[] db = discs[i];
            int col = (int) db[3];
            p.setShader(new RadialGradient(db[0] * w, db[1] * h, db[2] * minDim,
                new int[] { col, col, col & 0x00FFFFFF },
                new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(db[0] * w, db[1] * h, db[2] * minDim, p);
        }
        p.setShader(null);

        // lockscreen_navbar (320x56 at y=424): arcs sampled at x=0/80/160
        float top = TRAY_TOP * d - mOffY;
        Path rim = trayArc(w, top, 0f * d, 16f * d, h);
        Path glass = trayArc(w, top, 5f * d, 23f * d, h);
        Path base = trayArc(w, top, 32f * d, 44f * d, h);

        p.setShader(new LinearGradient(0, top, 0, top + 23f * d,
            0x5C1A1A1A, 0x54151515, Shader.TileMode.CLAMP));
        c.drawPath(rim, p);
        p.setShader(new LinearGradient(0, top + 5f * d, 0, top + 44f * d,
            0xB38D8D8D, 0xB3555555, Shader.TileMode.CLAMP));
        c.drawPath(glass, p);
        p.setShader(new LinearGradient(0, top + 32f * d, 0, h,
            0xB31F1F1F, 0xAB101010, Shader.TileMode.CLAMP));
        c.drawPath(base, p);
        p.setShader(null);

        // 1px #B0B0B0 lip along the glass edge
        Path lip = new Path();
        int steps = 32;
        for (int i = 0; i <= steps; i++) {
            float x = w * i / (float) steps;
            float t = (x - w * 0.5f) / (w * 0.5f);
            float y = top + 5.5f * d + 18f * d * t * t;
            if (i == 0) lip.moveTo(x, y);
            else lip.lineTo(x, y);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d));
        p.setColor(0xB3B0B0B0);
        c.drawPath(lip, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Area under a parabola dipping from topOff (centre) to edgeOff (sides). */
    private static Path trayArc(int w, float top, float centreOff, float edgeOff, int h) {
        Path p = new Path();
        int steps = 32;
        for (int i = 0; i <= steps; i++) {
            float x = w * i / (float) steps;
            float t = (x - w * 0.5f) / (w * 0.5f);
            float y = top + centreOff + (edgeOff - centreOff) * t * t;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        p.lineTo(w, h);
        p.lineTo(0, h);
        p.close();
        return p;
    }

    private Bitmap renderRing(float d, boolean armed) {
        float outerR = RING_OUTER * d;
        float band = RING_BAND * d;
        float glow = armed ? 18f * d : 3f * d;
        int px = Math.round((outerR + glow) * 2f) + 2;
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = px * 0.5f, cy = px * 0.5f;
        float innerR = outerR - band;

        if (armed) {
            p.setShader(new RadialGradient(cx, cy, outerR + glow,
                new int[] { 0x007FB118, 0x907FB118, 0x007FB118 },
                new float[] { 0f, (outerR - 2f * d) / (outerR + glow), 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, outerR + glow, p);
            p.setShader(null);
        }
        // soft contact shadow
        p.setColor(0x50000000);
        c.drawCircle(cx, cy + 1.5f * d, outerR + 1f * d, p);

        // translucent glass well
        p.setColor(armed ? 0x40274006 : 0x30000000);
        c.drawCircle(cx, cy, innerR, p);

        // conical brushed bezel: bright crown, dark flanks, second highlight at ~4 o'clock
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(band);
        int[] cols = armed
            ? new int[] { 0xFF9CD43A, 0xFF4E7C08, 0xFFB8EC60, 0xFFE6FFC0, 0xFFB8EC60, 0xFF4E7C08, 0xFF9CD43A }
            : new int[] { 0xFFB4B8BE, 0xFF5A5F66, 0xFFC8CCD2, 0xFFFAFBFC, 0xFFC8CCD2, 0xFF5A5F66, 0xFFB4B8BE };
        // SweepGradient starts at 3 o'clock; 0.75 == 12 o'clock (crown highlight)
        p.setShader(new SweepGradient(cx, cy, cols,
            new float[] { 0f, 0.25f, 0.62f, 0.75f, 0.88f, 0.98f, 1f }));
        c.drawCircle(cx, cy, outerR - band * 0.5f, p);
        p.setShader(null);

        // fine concentric brushing
        p.setStrokeWidth(Math.max(1f, 0.6f * d));
        for (int i = 1; i < 6; i++) {
            p.setColor((i & 1) == 0 ? 0x18FFFFFF : 0x14000000);
            c.drawCircle(cx, cy, innerR + band * i / 6f, p);
        }

        // inner dark groove + crisp inner catch-light, outer rim
        p.setStrokeWidth(Math.max(2f, 3f * d));
        p.setColor(0xFF383C42);
        c.drawCircle(cx, cy, innerR + 1f * d, p);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(armed ? 0xFFE4FFAA : 0xE6FFFFFF);
        c.drawCircle(cx, cy, innerR - 0.5f * d, p);
        p.setColor(armed ? 0xCC2E4A04 : 0xCC202326);
        c.drawCircle(cx, cy, outerR, p);
        p.setColor(armed ? 0x88E4FFAA : 0x66FFFFFF);
        c.drawCircle(cx, cy, outerR - 1.2f * d, p);
        return bmp;
    }

    /** lockscreen_shortcutpanel: 46px dark glass disc split by a horizon line (54x56 slot). */
    private Bitmap renderPanel(float d) {
        int pw = Math.round(54f * d), ph = Math.round(56f * d);
        Bitmap bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = pw * 0.5f, cy = ph * 0.5f, r = 23f * d;
        p.setShader(new LinearGradient(0, cy - r, 0, cy,
            0xD07A8A9C, 0xD03A4A5E, Shader.TileMode.CLAMP));
        c.save();
        c.clipRect(0, 0, pw, cy);
        c.drawCircle(cx, cy, r, p);
        c.restore();
        p.setShader(new LinearGradient(0, cy, 0, cy + r,
            0xE0142030, 0xE00A121C, Shader.TileMode.CLAMP));
        c.save();
        c.clipRect(0, cy, pw, ph);
        c.drawCircle(cx, cy, r, p);
        c.restore();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d));
        p.setColor(0xC0101820);
        c.drawCircle(cx, cy, r, p);
        return bmp;
    }

    /** 60x74 item: 46px icon centred in the 54x56 panel slot, 14sp label below (-4px). */
    private Bitmap renderItem(int i, float d) {
        int iw = Math.round(ITEM_W * d), ih = Math.round(ITEM_H * d);
        Bitmap bmp = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        int iconPx = Math.round(46f * d);
        Bitmap icon = SenseIcons.makeIcon(getContext(), SHORTCUT_ICONS[i], iconPx);
        float il = (iw - icon.getWidth()) * 0.5f;
        float it = (56f * d - icon.getHeight()) * 0.5f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(icon, il, it, p);
        icon.recycle();

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(14f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShadowLayer(1.2f, 1f * d, 1f * d, 0xFF000000);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float baseline = 52f * d - fm.top;
        String label = SHORTCUT_LABELS[i];
        float maxW = iw - 2f * d;
        float tw = mTextPaint.measureText(label);
        if (tw > maxW) mTextPaint.setTextScaleX(maxW / tw);
        c.drawText(label, iw * 0.5f, Math.min(baseline, ih - fm.descent), mTextPaint);
        mTextPaint.setTextScaleX(1f);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
        return bmp;
    }

    // ---------------------------------------------------------------- time status

    /** Recomputes the minute key; returns true when the visible time/date changed. */
    private boolean refreshTimeKey() {
        mCal.setTimeInMillis(System.currentTimeMillis());
        boolean is24 = DateFormat.is24HourFormat(getContext());
        mKeyBuf.setLength(0);
        mKeyBuf.append(is24 ? mCal.get(Calendar.HOUR_OF_DAY) : mCal.get(Calendar.HOUR))
               .append(':').append(mCal.get(Calendar.MINUTE))
               .append(is24 ? 'H' : (mCal.get(Calendar.AM_PM) == Calendar.AM ? 'A' : 'P'))
               .append(mCal.get(Calendar.DAY_OF_YEAR));
        if (mTimeKey.contentEquals(mKeyBuf)) return false;
        mTimeKey = mKeyBuf.toString();
        return true;
    }

    private void renderTimeBitmap() {
        int w = getWidth();
        if (w <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        int bh = Math.round(120f * d);
        if (mTimeBmp == null || mTimeBmp.isRecycled() || mTimeW != w) {
            if (mTimeBmp != null) mTimeBmp.recycle();
            mTimeBmp = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888);
            mTimeW = w;
        } else {
            mTimeBmp.eraseColor(0);
        }
        Canvas c = new Canvas(mTimeBmp);

        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hr = is24 ? mCal.get(Calendar.HOUR_OF_DAY) : mCal.get(Calendar.HOUR);
        if (!is24 && hr == 0) hr = 12;
        String time = (is24 && hr < 10 ? "0" : "") + hr + ":" + (mCal.get(Calendar.MINUTE) < 10 ? "0" : "")
                + mCal.get(Calendar.MINUTE);
        String ampm = is24 ? "" : (mCal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        String date = mDateFmt.format(mCal.getTime());

        float cx = w * 0.5f;
        float y0 = -mOffY; // stock time_status sits at keyguard y=0

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShadowLayer(1f, 1f * d, 1f * d, 0xFF000000);

        // carrier (14sp, marginTop 35px)
        mTextPaint.setTextSize(14f * d);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float carrierTop = y0 + 35f * d;
        c.drawText("iPod touch", cx, carrierTop - fm.top, mTextPaint);
        float carrierBottom = carrierTop + (fm.bottom - fm.top) + 2f * d;

        // time (48sp, marginTop -17px) with AM/PM (20sp) to its right
        mTextPaint.setTextSize(48f * d);
        fm = mTextPaint.getFontMetrics();
        float timeTop = carrierBottom - 17f * d;
        float timeBase = timeTop - fm.top;
        float timeW = mTextPaint.measureText(time);
        // Stock: time is centerHorizontal, AM/PM hangs toRightOf it
        float timeLeft = cx - timeW * 0.5f;
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        c.drawText(time, timeLeft, timeBase, mTextPaint);
        if (ampm.length() > 0) {
            mTextPaint.setTextSize(20f * d);
            Paint.FontMetrics afm = mTextPaint.getFontMetrics();
            c.drawText(ampm, timeLeft + timeW + 4f * d, timeTop + 18f * d - afm.top, mTextPaint);
        }
        float timeBottom = timeTop + (fm.bottom - fm.top) + 2f * d;

        // date (14sp, marginTop -11px)
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(14f * d);
        fm = mTextPaint.getFontMetrics();
        c.drawText(date, cx, timeBottom - 11f * d - fm.top, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }
}
