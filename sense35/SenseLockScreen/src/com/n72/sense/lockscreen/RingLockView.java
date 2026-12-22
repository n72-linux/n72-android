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
    // Stock item origins (screen px, 480-tall keyguard) placed on gentle arc above 158dp ring
    private static final float[] ITEM_X = { 11f, 91f, 170f, 250f };
    private static final float[] ITEM_Y = { 312f, 298f, 298f, 312f };
    private static final float ITEM_LIFT = 0f;
    private static final float ITEM_W = 60f;
    private static final float ITEM_H = 74f;
    private static final float TRAY_TOP = 424f;
    private static final float RING_OUTER = 79f; // 158dp diameter brushed-aluminum ring
    private static final float RING_BAND = 24f;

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
        recycleArtwork();
    }

    public void recycleArtwork() {
        if (mBgBitmap != null) { mBgBitmap.recycle(); mBgBitmap = null; }
        if (mRingRestBmp != null) { mRingRestBmp.recycle(); mRingRestBmp = null; }
        if (mRingArmedBmp != null) { mRingArmedBmp.recycle(); mRingArmedBmp = null; }
        if (mPanelBmp != null) { mPanelBmp.recycle(); mPanelBmp = null; }
        for (int i = 0; i < 4; i++) {
            if (mItemBmps[i] != null) { mItemBmps[i].recycle(); mItemBmps[i] = null; }
        }
        if (mTimeBmp != null) { mTimeBmp.recycle(); mTimeBmp = null; }
        mBgW = 0;
        mBgH = 0;
        mTimeW = 0;
        mTimeKey = "";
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
        mRestRingY = h - 18f * d;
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
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        // Full Sense 3.5 aurora gradient matching BokehBackgroundView
        p.setShader(new LinearGradient(0f, 0f, w, h * 0.88f,
            new int[] { 0xFF1638D8, 0xFF241A8C, 0xFF6B2496, 0xFF8A2E86, 0xFFE06C10, 0xFFF4A818 },
            new float[] { 0f, 0.22f, 0.45f, 0.62f, 0.84f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.86f, h * 0.14f, w * 0.46f,
            0x70249C58, 0x00249C58, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.16f, h * 0.82f, w * 0.54f,
            0x88122AA8, 0x00122AA8, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.52f, h * 0.58f, Math.min(w, h) * 0.44f,
            0x788A2E86, 0x008A2E86, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w * 0.86f, h * 0.78f, w * 0.44f,
            0xA8E06C10, 0x00E06C10, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        float minDim = Math.min(w, h);
        float[][] discs = {
            { 0.16f, 0.24f, 0.22f, 0x4260A8FF },
            { 0.72f, 0.28f, 0.22f, 0x46FFC860 },
            { 0.34f, 0.54f, 0.18f, 0x3A90C8FF },
            { 0.64f, 0.60f, 0.17f, 0x44FFA870 },
            { 0.46f, 0.74f, 0.14f, 0x3CFF78D0 },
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

        // Smoked-glass curved lockscreen_navbar bottom arch (alpha=179 / 0xB3, 17px rise)
        float top = TRAY_TOP * d - mOffY;
        Path rim = trayArc(w, top, 0f * d, 17f * d, h);
        Path glass = trayArc(w, top, 3f * d, 20f * d, h);
        Path base = trayArc(w, top, 28f * d, 42f * d, h);

        p.setShader(new LinearGradient(0f, top, 0f, top + 20f * d,
            0x70181818, 0x70121212, Shader.TileMode.CLAMP));
        c.drawPath(rim, p);
        p.setShader(new LinearGradient(0f, top + 3f * d, 0f, top + 32f * d,
            0xB3767676, 0xB3383838, Shader.TileMode.CLAMP));
        c.drawPath(glass, p);
        p.setShader(new LinearGradient(0f, top + 28f * d, 0f, h,
            0xB3202020, 0xB3101012, Shader.TileMode.CLAMP));
        c.drawPath(base, p);
        p.setShader(null);

        // 1px #C0C0C0 lip along the arch edge
        Path lip = new Path();
        int steps = 32;
        for (int i = 0; i <= steps; i++) {
            float x = w * i / (float) steps;
            float t = (x - w * 0.5f) / (w * 0.5f);
            float y = top + 3.5f * d + 17f * d * t * t;
            if (i == 0) lip.moveTo(x, y);
            else lip.lineTo(x, y);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d));
        p.setColor(0xB3C0C0C0);
        c.drawPath(lip, p);
        p.setStyle(Paint.Style.FILL);

        // Subtle hint above the icons
        mTextPaint.setShader(null);
        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTextSize(11.5f * d);
        mTextPaint.setColor(0xD8F2F2F2);
        mTextPaint.setShadowLayer(1.2f, 0f, 1f * d, 0xCC000000);
        c.drawText("Drag ring up to unlock", w * 0.5f, (268f * d) - mOffY, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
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

        // Brushed-aluminum conical bezel: solid metallic silver-gray sweep
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(band);
        int[] cols = armed
            ? new int[] { 0xFF537C08, 0xFFB8EC60, 0xFFE6FFC0, 0xFFB8EC60, 0xFF4E7C08, 0xFFB8EC60, 0xFFDDFFAA, 0xFF537C08 }
            : new int[] { 0xFF5E6268, 0xFF8E949C, 0xFFDCDFE4, 0xFFF5F6F8, 0xFF8E949C, 0xFF5E6268, 0xFFF5F6F8, 0xFF5E6268 };
        // SweepGradient starts at 3 o'clock (0.0), 6 o'clock (0.25), 9 o'clock (0.50), 12 o'clock (0.75)
        p.setShader(new SweepGradient(cx, cy, cols,
            new float[] { 0f, 0.14f, 0.25f, 0.32f, 0.50f, 0.64f, 0.75f, 1f }));
        c.drawCircle(cx, cy, outerR - band * 0.5f, p);
        p.setShader(null);

        // fine concentric lathe lines
        p.setStrokeWidth(Math.max(1f, 0.6f * d));
        for (int i = 1; i < 8; i++) {
            p.setColor((i & 1) == 0 ? 0x1AFFFFFF : 0x18000000);
            c.drawCircle(cx, cy, innerR + band * i / 8f, p);
        }

        // Narrow 2.5dp #3A3E44 inner bevel + 1px #E0E0E0 inner lip + crisp outer rim
        p.setStrokeWidth(Math.max(1.5f, 2.5f * d));
        p.setColor(armed ? 0xFF2E4A04 : 0xFF3A3E44);
        c.drawCircle(cx, cy, innerR + 1.25f * d, p);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(armed ? 0xFFE4FFAA : 0xFFE0E0E0);
        c.drawCircle(cx, cy, innerR - 0.5f * d, p);
        p.setColor(armed ? 0xCC2E4A04 : 0xCC202326);
        c.drawCircle(cx, cy, outerR, p);
        p.setColor(armed ? 0x88E4FFAA : 0x70FFFFFF);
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
        float sx = w / 320f;
        int bh = Math.round(240f * d);
        if (mTimeBmp == null || mTimeBmp.isRecycled() || mTimeW != w) {
            if (mTimeBmp != null) mTimeBmp.recycle();
            mTimeBmp = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888);
            mTimeW = w;
        } else {
            mTimeBmp.eraseColor(0);
        }
        Canvas c = new Canvas(mTimeBmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hr = is24 ? mCal.get(Calendar.HOUR_OF_DAY) : mCal.get(Calendar.HOUR);
        if (!is24 && hr == 0) hr = 12;
        String hourStr = (is24 && hr < 10 ? "0" : "") + hr;
        String minStr = (mCal.get(Calendar.MINUTE) < 10 ? "0" : "") + mCal.get(Calendar.MINUTE);
        String ampm = is24 ? "" : (mCal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        String date = mDateFmt.format(mCal.getTime());

        // Neutral smoked-glass backing card behind the 110x122 flip clock + date/weather strip
        float baseLeft = Math.round(10f * sx);
        float baseRight = Math.round(309f * sx);
        float baseTop = Math.max(46f * d - mOffY, 26f * d);
        float baseBot = Math.min(bh - 8f * d, baseTop + 162f * d);
        float hrR = 10f * d;

        p.setColor(0x52000000);
        c.drawRoundRect(new RectF(baseLeft, baseTop + 3f * d, baseRight, baseBot + 4f * d), hrR, hrR, p);

        RectF housing = new RectF(baseLeft, baseTop, baseRight, baseBot);
        Path hp = new Path();
        hp.addRoundRect(housing, hrR, hrR, Path.Direction.CW);
        c.save();
        c.clipPath(hp);
        float shelfY = baseTop + (baseBot - baseTop) * 0.42f;
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0f, baseTop, 0f, shelfY,
            0xB3858585, 0xB3393939, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, baseTop, baseRight, shelfY, p);
        p.setShader(new LinearGradient(0f, shelfY, 0f, baseBot,
            0xB3232323, 0xB31A1A1A, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, shelfY, baseRight, baseBot, p);
        p.setShader(new RadialGradient(w * 0.50f, baseBot - 8f * d, (baseRight - baseLeft) * 0.45f,
            0xB34D4D4D, 0x004D4D4D, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, shelfY - 12f * d, baseRight, baseBot, p);
        p.setShader(null);
        p.setColor(0xB3D4D4D4);
        c.drawRect(baseLeft, baseTop, baseRight, baseTop + Math.max(1f, 1.2f * d), p);
        c.restore();

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(0x70000000);
        c.drawRoundRect(new RectF(baseLeft + 0.5f, baseTop + 0.5f, baseRight - 0.5f, baseBot - 0.5f), hrR, hrR, p);
        p.setStyle(Paint.Style.FILL);

        // Portrait 3-leaf stacked flip cards (110x122)
        float cardW = 110f * sx;
        float cardH = 122f * d;
        float cardTop = Math.max(4f * d, baseTop - 13f * d);
        drawLockFlipCard(c, p, 37f * sx, cardTop, cardW, cardH, hourStr, ampm, d);
        drawLockFlipCard(c, p, 172f * sx, cardTop, cardW, cardH, minStr, "", d);

        // Subtle carrier / date strip inside lower tray of housing
        float infoY = cardTop + cardH + 22f * d;
        mTextPaint.setShader(null);
        mTextPaint.setTypeface(Typeface.SANS_SERIF);
        mTextPaint.setTextScaleX(1f);
        mTextPaint.setShadowLayer(1.2f, 0f, 1f * d, 0xDD000000);

        mTextPaint.setTextAlign(Paint.Align.LEFT);
        mTextPaint.setColor(0xFFF6F8FA);
        mTextPaint.setTextSize(12.5f * d);
        c.drawText("iPod touch", baseLeft + 12f * d, infoY - 3f * d, mTextPaint);
        mTextPaint.setColor(0xFFC8CDD4);
        mTextPaint.setTextSize(10f * d);
        c.drawText("Wi-Fi", baseLeft + 12f * d, infoY + 11f * d, mTextPaint);

        mTextPaint.setTextAlign(Paint.Align.RIGHT);
        mTextPaint.setColor(0xFFE6EAEE);
        mTextPaint.setTextSize(11f * d);
        c.drawText(date, baseRight - 12f * d, infoY + 4f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);
    }

    private void drawLockFlipCard(Canvas c, Paint p, float x, float y, float w, float h,
                                  String text, String tag, float d) {
        float r = 7f * d;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        // Drop shadow + 3 staggered leaf edges top and bottom
        p.setColor(0x5A000000);
        c.drawRoundRect(new RectF(x + 1f * d, y + 6f * d, x + w + 1f * d, y + h + 7f * d), r, r, p);
        p.setColor(0xFF9EA2A8);
        c.drawRoundRect(new RectF(x, y + 3.6f * d, x + w, y + h + 4.2f * d), r, r, p);
        p.setColor(0xFFBFC3C8);
        c.drawRoundRect(new RectF(x, y + 1.8f * d, x + w, y + h + 2.2f * d), r, r, p);
        p.setColor(0xFFDCDFE3);
        c.drawRoundRect(new RectF(x, y - 2.6f * d, x + w, y + h + 0.6f * d), r, r, p);
        p.setColor(0xFFCACDD2);
        c.drawRoundRect(new RectF(x, y - 1.3f * d, x + w, y + h), r, r, p);

        mRect.set(x, y, x + w, y + h);
        c.save();
        c.clipRect(x - 1f, y - 1f, x + w + 1f, y + h * 0.5f - 0.5f * d);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0f, y, 0f, y + h * 0.5f,
            0xFFF4F5F7, 0xFFD4D7DC, Shader.TileMode.CLAMP));
        c.drawRoundRect(mRect, r, r, p);
        p.setShader(null);
        c.restore();

        c.save();
        c.clipRect(x - 1f, y + h * 0.5f + 0.5f * d, x + w + 1f, y + h + 1f);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0f, y + h * 0.5f, 0f, y + h,
            new int[] { 0xFFECEDF0, 0xFFE4E6EA, 0xFFCFD2D8 },
            new float[] { 0f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        c.drawRoundRect(mRect, r, r, p);
        p.setShader(null);
        c.restore();

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(0xFF909090);
        c.drawRoundRect(mRect, r, r, p);
        p.setStyle(Paint.Style.FILL);

        // Two-zone split-metal bold condensed digits
        float fontSz = h * 0.86f;
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextScaleX(text.length() >= 2 ? 0.72f : 0.78f);
        mTextPaint.setTextSize(fontSz);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        float cx = x + w * 0.5f;
        float baseline = y + h * 0.50f + 0.34f * fontSz;

        c.save();
        c.clipRect(x, y, x + w, y + h * 0.5f - 0.5f * d);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShader(new LinearGradient(0f, y + h * 0.08f, 0f, y + h * 0.5f,
            new int[] { 0xFF646464, 0xFF222222, 0xFF000000 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawText(text, cx, baseline, mTextPaint);
        mTextPaint.setShader(null);
        c.restore();

        c.save();
        c.clipRect(x, y + h * 0.5f + 0.5f * d, x + w, y + h);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setShader(new LinearGradient(0f, y + h * 0.5f, 0f, y + h * 0.92f,
            new int[] { 0xFF383838, 0xFF1C1C1C, 0xFF000000 },
            new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP));
        c.drawText(text, cx, baseline, mTextPaint);
        mTextPaint.setShader(null);
        c.restore();

        mTextPaint.setTextScaleX(1f);
        if (tag.length() > 0) {
            mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            mTextPaint.setTextSize(9.5f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            mTextPaint.setColor(0xFF141414);
            c.drawText(tag, x + 6f * d, y + h - 7f * d, mTextPaint);
        }

        // Crisp 1.2dp #767A80 fold crease + subtle lower specular
        p.setColor(0xFF767A80);
        c.drawRect(x + 1f, y + h * 0.5f - 0.6f * d, x + w - 1f, y + h * 0.5f + 0.6f * d, p);
        p.setColor(0x60FFFFFF);
        c.drawRect(x + 1f, y + h * 0.5f + 0.6f * d, x + w - 1f, y + h * 0.5f + 1.2f * d, p);
    }
}
