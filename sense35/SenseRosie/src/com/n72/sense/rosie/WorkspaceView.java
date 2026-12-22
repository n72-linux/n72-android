package com.n72.sense.rosie;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Scroller;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * 5-panel horizontal HTC Sense 3.5 workspace with:
 * - Page 0: Live iPod Hardware Status (/proc/meminfo, kernel compat)
 * - Page 1: Sense Now Playing widget (synced with SenseMusic)
 * - Page 2 (Center): Iconic Flip Clock + Weather + 4x2 Sense App Grid
 * - Page 3: Sense Quick Controls (Carousel, Lockscreen, Weather, Settings)
 * - Page 4: Media & Utilities Favorites
 */
public final class WorkspaceView extends ViewGroup {
    public interface Listener {
        void onScrollProgress(float norm0to1);
        void onPageChanged(int page);
        void onFastFlick(float velocityX);
        void onPinchIn();
        void onOpenCarousel();
        void onOpenLockscreen();
        void onOpenMusic();
    }

    private final Scroller mScroller;
    private final int mTouchSlop;
    private VelocityTracker mTracker;
    private Listener mListener;

    private int mCurrentPage = 2;
    private int mLastLayoutW = -1;
    private float mDownX;
    private float mLastX;
    private boolean mDragging = false;
    private float mPinchStartDist = -1f;
    private boolean mPinchTriggered = false;

    private FlipClockWeatherView mFlipClock;
    private TextView mNowTitle;
    private TextView mNowArtist;
    private TextView mStatusText;

    public WorkspaceView(Context context, Listener listener) {
        super(context);
        mListener = listener;
        mScroller = new Scroller(context);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        buildPanels(context);
    }

    private void buildPanels(Context ctx) {
        float d = getResources().getDisplayMetrics().density;
        int iconPx = (int) (48 * d);

        // Panel 0: Hardware Status Card
        LinearLayout p0 = makeCardPanel(ctx, "iPod touch 2G (n72) Status");
        mStatusText = new TextView(ctx);
        mStatusText.setTextColor(0xFFE6ECF2);
        mStatusText.setTextSize(12.5f);
        mStatusText.setPadding((int) (12 * d), (int) (8 * d), (int) (12 * d), (int) (12 * d));
        p0.addView(mStatusText);
        refreshHardwareStatus();
        addView(wrapPanel(ctx, p0, d));

        // Panel 1: Sense Now Playing Card
        LinearLayout p1 = makeCardPanel(ctx, "HTC Sense Music");
        mNowTitle = new TextView(ctx);
        mNowTitle.setText("No track playing");
        mNowTitle.setTextColor(Color.WHITE);
        mNowTitle.setTextSize(15f);
        mNowTitle.setPadding((int) (12 * d), (int) (10 * d), (int) (12 * d), (int) (2 * d));
        p1.addView(mNowTitle);

        mNowArtist = new TextView(ctx);
        mNowArtist.setText("Tap below to open Sense Music");
        mNowArtist.setTextColor(0xFFB8C4D0);
        mNowArtist.setTextSize(12.5f);
        mNowArtist.setPadding((int) (12 * d), 0, (int) (12 * d), (int) (12 * d));
        p1.addView(mNowArtist);

        Button openMusic = makeSenseButton(ctx, "Open Cover-Flow Player");
        openMusic.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenMusic(); }
        });
        p1.addView(openMusic);
        addView(wrapPanel(ctx, p1, d));

        // Panel 2 (Center): Iconic Sense 3.5 Home (Flip Clock + Weather + 4x2 grid)
        LinearLayout p2 = new LinearLayout(ctx);
        p2.setOrientation(LinearLayout.VERTICAL);
        mFlipClock = new FlipClockWeatherView(ctx);
        LinearLayout.LayoutParams clockLp = new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, (int) (184 * d));
        clockLp.topMargin = (int) (4 * d);
        p2.addView(mFlipClock, clockLp);

        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setGravity(Gravity.CENTER_VERTICAL);
        grid.setPadding((int) (6 * d), (int) (4 * d), (int) (6 * d), (int) (2 * d));

        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(makeShortcutTile(ctx, "Music", SenseIcons.ICON_MUSIC, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenMusic(); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row1.addView(makeShortcutTile(ctx, "Photos", SenseIcons.ICON_PHOTOS, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { launchIntentOrToast(Intent.ACTION_VIEW, "image/*"); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row1.addView(makeShortcutTile(ctx, "Clock", SenseIcons.ICON_CLOCK, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { mFlipClock.triggerFlipDemo(); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row1.addView(makeShortcutTile(ctx, "Weather", SenseIcons.ICON_WEATHER, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { mFlipClock.cycleWeatherCondition(); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, (int) (6 * d), 0, 0);
        row2.addView(makeShortcutTile(ctx, "Browser", SenseIcons.ICON_BROWSER, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { launchActionOrToast("android.intent.action.WEB_SEARCH"); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row2.addView(makeShortcutTile(ctx, "Lockscreen", SenseIcons.ICON_LOCK, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenLockscreen(); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row2.addView(makeShortcutTile(ctx, "Carousel", SenseIcons.ICON_CALC, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenCarousel(); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        row2.addView(makeShortcutTile(ctx, "Settings", SenseIcons.ICON_SETTINGS, iconPx, new OnClickListener() {
            @Override public void onClick(View v) { launchActionOrToast(Settings.ACTION_SETTINGS); }
        }), new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        grid.addView(row1);
        grid.addView(row2);
        p2.addView(grid, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        addView(p2);

        // Panel 3: Quick Controls
        LinearLayout p3 = makeCardPanel(ctx, "Sense Quick Controls");
        Button bCarousel = makeSenseButton(ctx, "Launch 3D Spinning Carousel");
        bCarousel.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenCarousel(); }
        });
        Button bLock = makeSenseButton(ctx, "Preview Ring Lockscreen");
        bLock.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { if (mListener != null) mListener.onOpenLockscreen(); }
        });
        Button bSettings = makeSenseButton(ctx, "Android System Settings");
        bSettings.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { launchActionOrToast(Settings.ACTION_SETTINGS); }
        });
        p3.addView(bCarousel);
        p3.addView(bLock);
        p3.addView(bSettings);
        addView(wrapPanel(ctx, p3, d));

        // Panel 4: Sense Shortcuts
        LinearLayout p4 = makeCardPanel(ctx, "iPod Essentials");
        Button bWifi = makeSenseButton(ctx, "Wi-Fi & Network Settings");
        bWifi.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { launchActionOrToast(Settings.ACTION_WIFI_SETTINGS); }
        });
        Button bDisp = makeSenseButton(ctx, "Display & Brightness");
        bDisp.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { launchActionOrToast(Settings.ACTION_DISPLAY_SETTINGS); }
        });
        p4.addView(bWifi);
        p4.addView(bDisp);
        addView(wrapPanel(ctx, p4, d));
    }

    private FrameLayout wrapPanel(Context ctx, View card, float d) {
        FrameLayout wrap = new FrameLayout(ctx);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.leftMargin = (int) (14 * d);
        lp.rightMargin = (int) (14 * d);
        lp.topMargin = (int) (18 * d);
        wrap.addView(card, lp);
        return wrap;
    }

    private LinearLayout makeCardPanel(Context ctx, String titleText) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC161B24);
        bg.setCornerRadius(10f * d);
        bg.setStroke((int) (1.2f * d), 0x55FFFFFF);
        card.setBackgroundDrawable(bg);
        card.setPadding(0, 0, 0, (int) (10 * d));

        TextView hdr = new TextView(ctx);
        hdr.setText(titleText);
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(14f);
        hdr.setShadowLayer(1.5f, 0f, 1f, 0xCC000000);
        hdr.setPadding((int) (12 * d), (int) (9 * d), (int) (12 * d), (int) (8 * d));
        GradientDrawable hdrBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF4C535E, 0xFF282D34 });
        float[] radii = new float[] { 9f * d, 9f * d, 9f * d, 9f * d, 0f, 0f, 0f, 0f };
        hdrBg.setCornerRadii(radii);
        hdr.setBackgroundDrawable(hdrBg);
        card.addView(hdr);
        return card;
    }

    private Button makeSenseButton(Context ctx, String text) {
        float d = getResources().getDisplayMetrics().density;
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12.5f);
        b.setShadowLayer(1.2f, 0f, 1f, 0xBB000000);
        GradientDrawable normal = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF545C68, 0xFF2D333B, 0xFF1F242A });
        normal.setCornerRadius(6f * d);
        normal.setStroke((int) Math.max(1f, 1f * d), 0x889AA4B2);
        GradientDrawable pressed = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFFA2EA28, 0xFF7FB118, 0xFF537C08 });
        pressed.setCornerRadius(6f * d);
        pressed.setStroke((int) Math.max(1f, 1.2f * d), 0xFFD0F7A7);
        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_pressed }, pressed);
        sld.addState(new int[] {}, normal);
        b.setBackgroundDrawable(sld);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (12 * d), (int) (8 * d), (int) (12 * d), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private View makeShortcutTile(Context ctx, String label, int iconKind, int iconPx, OnClickListener click) {
        float d = getResources().getDisplayMetrics().density;
        int tileW = (int) (76 * d);
        int tileH = iconPx + (int) (24 * d);

        // Pre-bake icon + dark rounded pill + drop-shadowed label once -> 1 GPU quad per tile
        Bitmap tileBmp = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(tileBmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);

        Bitmap iconBmp = SenseIcons.makeIcon(ctx, iconKind, iconPx);
        float ix = (tileW - iconPx) * 0.5f;
        c.drawBitmap(iconBmp, ix, 2f * d, p);
        iconBmp.recycle();

        android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(11f * d);
        tp.setTextAlign(android.graphics.Paint.Align.CENTER);
        tp.setTypeface(android.graphics.Typeface.SANS_SERIF);
        float textW = tp.measureText(label);
        float pillW = Math.min(tileW - 2f * d, textW + 12f * d);
        float pillH = 16f * d;
        float pillTop = 2f * d + iconPx + 2.5f * d;
        float pillL = (tileW - pillW) * 0.5f;
        android.graphics.RectF pillR = new android.graphics.RectF(pillL, pillTop, pillL + pillW, pillTop + pillH);

        p.setColor(0x960A0A0C);
        c.drawRoundRect(pillR, 8f * d, 8f * d, p);

        android.graphics.Paint.FontMetrics fm = tp.getFontMetrics();
        float ty = pillTop + pillH * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        tp.setColor(0xFF000000);
        c.drawText(label, tileW * 0.5f + 1f, ty + 1f, tp);
        tp.setColor(0xFFFFFFFF);
        c.drawText(label, tileW * 0.5f, ty, tp);

        ImageView tile = new ImageView(ctx);
        tile.setScaleType(ImageView.ScaleType.CENTER);
        tile.setImageBitmap(tileBmp);
        tile.setClickable(true);
        tile.setOnClickListener(click);

        android.graphics.drawable.StateListDrawable sel = new android.graphics.drawable.StateListDrawable();
        sel.addState(new int[] { android.R.attr.state_pressed }, new android.graphics.drawable.ColorDrawable(0x557FB118));
        sel.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0));
        tile.setBackgroundDrawable(sel);
        return tile;
    }

    private void launchActionOrToast(String action) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception e) {
            Toast.makeText(getContext(), "Not installed in minimal image", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchIntentOrToast(String action, String mime) {
        try {
            Intent i = new Intent(action);
            i.setType(mime);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception e) {
            Toast.makeText(getContext(), "No handler installed", Toast.LENGTH_SHORT).show();
        }
    }

    public void updateNowPlaying(String title, String artist) {
        if (mNowTitle != null) mNowTitle.setText(title != null ? title : "No track playing");
        if (mNowArtist != null) mNowArtist.setText(artist != null ? artist : "");
    }

    public void refreshHardwareStatus() {
        if (mStatusText == null) return;
        String mem = "RAM: unknown";
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/meminfo"));
            String total = br.readLine();
            String free = br.readLine();
            if (total != null && free != null) {
                mem = total.trim() + "\n" + free.trim();
            }
        } catch (Exception ignored) {
        } finally {
            try { if (br != null) br.close(); } catch (Exception ignored) {}
        }
        mStatusText.setText(
            "Device: Apple iPod touch 2G (n72)\n"
            + "SoC: S5L8720 ARM1176 + PowerVR MBX\n"
            + "Shell: Minimal HTC Sense 3.5 (API 10)\n\n"
            + mem);
    }

    public int getCurrentPage() {
        return mCurrentPage;
    }

    public void snapToPage(int page) {
        page = Math.max(0, Math.min(getChildCount() - 1, page));
        mCurrentPage = page;
        int w = getWidth();
        if (w > 0) {
            int dx = page * w - getScrollX();
            mScroller.startScroll(getScrollX(), 0, dx, 0, 260);
            invalidate();
        }
        if (mListener != null) mListener.onPageChanged(mCurrentPage);
    }

    public void jumpToPageImmediate(int page) {
        page = Math.max(0, Math.min(getChildCount() - 1, page));
        mCurrentPage = page;
        if (!mScroller.isFinished()) mScroller.abortAnimation();
        scrollTo(page * getWidth(), 0);
        if (mListener != null) mListener.onPageChanged(mCurrentPage);
    }

    public Bitmap[] capturePanelThumbnails(int thumbW, int thumbH) {
        return capturePanelThumbnails(thumbW, thumbH, true);
    }

    public Bitmap[] capturePanelThumbnails(int thumbW, int thumbH, boolean rgb565) {
        int n = getChildCount();
        Bitmap[] out = new Bitmap[n];
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        Bitmap.Config cfg = rgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        for (int i = 0; i < n; i++) {
            Bitmap b = Bitmap.createBitmap(thumbW, thumbH, cfg);
            Canvas c = new Canvas(b);
            c.drawColor(0xFF141C28);
            c.scale((float) thumbW / w, (float) thumbH / h);
            getChildAt(i).draw(c);
            out[i] = b;
        }
        return out;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int cw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cw, ch);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).layout(i * w, 0, (i + 1) * w, h);
        }
        if (w != mLastLayoutW || (changed && !mDragging && mScroller.isFinished())) {
            scrollTo(mCurrentPage * w, 0);
        }
        mLastLayoutW = w;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int sx = getScrollX();
        int w = getWidth();
        long drawingTime = getDrawingTime();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            if (w > 0 && (child.getRight() <= sx || child.getLeft() >= sx + w)) continue;
            drawChild(canvas, child, drawingTime);
        }
    }

    @Override
    public void computeScroll() {
        if (mScroller.computeScrollOffset()) {
            scrollTo(mScroller.getCurrX(), mScroller.getCurrY());
            int maxScroll = Math.max(1, (getChildCount() - 1) * getWidth());
            if (mListener != null) mListener.onScrollProgress(getScrollX() / (float) maxScroll);
            postInvalidate();
        }
    }

    private static float pointerDist(MotionEvent ev) {
        float dx = ev.getX(0) - ev.getX(1);
        float dy = ev.getY(0) - ev.getY(1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getPointerCount() >= 2 && !mDragging) {
            mPinchStartDist = pointerDist(ev);
            mPinchTriggered = false;
            return true;
        }
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!mScroller.isFinished()) mScroller.abortAnimation();
            mDownX = ev.getX();
            mLastX = mDownX;
            mDragging = false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (Math.abs(ev.getX() - mDownX) > mTouchSlop) {
                mDragging = true;
                mLastX = ev.getX();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getPointerCount() >= 2 && !mDragging) {
            float dist = pointerDist(ev);
            float pinchThresh = 72f * getResources().getDisplayMetrics().density;
            if (mPinchStartDist < 0f) mPinchStartDist = dist;
            if (!mPinchTriggered && (mPinchStartDist - dist) > pinchThresh) {
                mPinchTriggered = true;
                if (mListener != null) mListener.onPinchIn();
            }
            return true;
        }
        mPinchStartDist = -1f;

        if (mTracker == null) mTracker = VelocityTracker.obtain();
        mTracker.addMovement(ev);

        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!mScroller.isFinished()) mScroller.abortAnimation();
            mDownX = ev.getX();
            mLastX = mDownX;
            mDragging = true;
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = mLastX - ev.getX();
            mLastX = ev.getX();
            int maxScroll = Math.max(0, (getChildCount() - 1) * getWidth());
            int nx = Math.max(0, Math.min(maxScroll, Math.round(getScrollX() + dx)));
            scrollTo(nx, 0);
            if (maxScroll > 0 && mListener != null) {
                mListener.onScrollProgress(nx / (float) maxScroll);
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mDragging = false;
            mTracker.computeCurrentVelocity(1000);
            float vx = mTracker.getXVelocity();
            mTracker.recycle();
            mTracker = null;

            if (Math.abs(vx) > 1650f && mListener != null) {
                mListener.onFastFlick(vx);
                return true;
            }

            int w = Math.max(1, getWidth());
            int target = (getScrollX() + w / 2) / w;
            if (vx > 450f) target = mCurrentPage - 1;
            else if (vx < -450f) target = mCurrentPage + 1;
            snapToPage(target);
            return true;
        }
        return true;
    }
}
