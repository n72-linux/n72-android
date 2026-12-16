package com.n72.sense.rosie;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Sense 3.5 App Drawer matched to the stock Pico all_apps_tab_view / all_apps_tab layouts:
 * - 54px HeaderBarMiddle: dark woven mesh (common_app_bkg look) under a translucent gloss
 *   (#74B9B9B9 -> #55787878 upper half, #3A000000 lower half), 20px white title.
 * - 4-column grid of 91px cells (48px icon, 13sp label, 5dp top padding, 8px right pad).
 * - 56px CarouselWidget tab strip on the same mesh: rest tabs translucent
 *   #8044464A -> #80020202, selected tab two-step HTC lime #9FE124->#8ABC32 | #6BA50F->#4D790E,
 *   each with a glyph above an 11sp label (All | Frequent | Downloaded).
 */
public final class AppDrawerView extends LinearLayout {
    public interface Listener {
        void onAppLaunched();
        void onCloseDrawer();
    }

    private static final class AppEntry {
        String label;
        String pkg;
        String cls;
        Drawable icon;
        boolean isSystem;
    }

    private static Bitmap sMesh;

    private final List<AppEntry> mAllApps = new ArrayList<AppEntry>();
    private final List<AppEntry> mShownApps = new ArrayList<AppEntry>();
    private final android.os.Handler mUiHandler = new android.os.Handler();
    private final GridView mGrid;
    private final AppAdapter mAdapter;
    private final Button[] mTabs = new Button[3];
    private final Drawable[][] mTabBgs = new Drawable[3][2];
    private final Listener mListener;
    private int mTab = 0;
    private volatile boolean mLoaded = false;
    private volatile boolean mLoading = false;

    public AppDrawerView(Context context, Listener listener) {
        super(context);
        mListener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF191919); // window_background, opaque (no blend on MBX)

        float d = getResources().getDisplayMetrics().density;

        // Sense HeaderBarMiddle (54px): woven mesh + translucent two-step gloss
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (10 * d), 0, (int) (6 * d), 0);
        GradientDrawable hdrShade = new GradientDrawable();
        hdrShade.setColor(0x3A000000);
        GradientDrawable hdrGloss = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0x74B9B9B9, 0x55787878 });
        LayerDrawable hdrBg = new LayerDrawable(new Drawable[] { makeMesh(d), hdrShade, hdrGloss });
        hdrBg.setLayerInset(2, 0, 0, 0, (int) (27 * d));
        header.setBackgroundDrawable(hdrBg);

        TextView title = new TextView(context);
        title.setText("All apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20f);
        title.setShadowLayer(1f, 0f, -1f, 0xFF000000);
        header.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button closeBtn = new Button(context);
        closeBtn.setText("Home");
        closeBtn.setTextSize(14f);
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setPadding((int) (10 * d), 0, (int) (10 * d), 0);
        closeBtn.setShadowLayer(1f, 0f, -1f, 0xFF000000);
        closeBtn.setBackgroundDrawable(makeSmallButton(d));
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (mListener != null) mListener.onCloseDrawer();
            }
        });
        header.addView(closeBtn, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) (34 * d)));
        addView(header, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (54 * d)));

        View sep = new View(context);
        sep.setBackgroundColor(0xFF000000);
        addView(sep, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        mGrid = new GridView(context);
        mGrid.setNumColumns(4);
        mGrid.setVerticalSpacing(0);
        mGrid.setHorizontalSpacing(0);
        mGrid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        mGrid.setPadding(0, (int) (2 * d), (int) (8 * d), 0); // application_boxed_padding_right
        mGrid.setCacheColorHint(0);
        mGrid.setSelector(makeCellSelector(d));
        mAdapter = new AppAdapter();
        mGrid.setAdapter(mAdapter);
        mGrid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < mShownApps.size()) {
                    AppEntry e = mShownApps.get(pos);
                    Intent i = new Intent(Intent.ACTION_MAIN);
                    i.addCategory(Intent.CATEGORY_LAUNCHER);
                    i.setClassName(e.pkg, e.cls);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        getContext().startActivity(i);
                        if (mListener != null) mListener.onAppLaunched();
                    } catch (Exception ignored) { }
                }
            }
        });
        addView(mGrid, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Sense 3.5 CarouselWidget strip (56px): All | Frequent | Downloaded
        LinearLayout tabBar = new LinearLayout(context);
        tabBar.setOrientation(HORIZONTAL);
        tabBar.setBackgroundDrawable(makeMesh(d));
        tabBar.setPadding(0, 1, 0, 0);
        String[] labels = { "All", "Frequent", "Downloaded" };
        for (int i = 0; i < 3; i++) {
            mTabBgs[i][0] = makeTabBackground(false, d);
            mTabBgs[i][1] = makeTabBackground(true, d);
            mTabs[i] = makeTabButton(labels[i], i, d);
            tabBar.addView(mTabs[i], new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        updateTabStyles();
        addView(tabBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (56 * d)));

        reloadApps();
    }

    private Button makeTabButton(String label, final int idx, float d) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11f);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setShadowLayer(1f, 0f, -1f, 0xFF000000);
        b.setPadding((int) (2 * d), (int) (5 * d), (int) (2 * d), (int) (3 * d));
        b.setCompoundDrawablePadding(0);
        b.setCompoundDrawablesWithIntrinsicBounds(null, makeTabGlyph(idx, d), null, null);
        b.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                mTab = idx;
                updateTabStyles();
                filterApps();
            }
        });
        return b;
    }

    private void updateTabStyles() {
        for (int i = 0; i < 3; i++) {
            mTabs[i].setBackgroundDrawable(mTabBgs[i][i == mTab ? 1 : 0]);
        }
    }

    /** common_tab_button_center_*: rest = translucent charcoal, selected/pressed = two-step lime. */
    private static Drawable makeTabBackground(boolean selected, float d) {
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_pressed },
            twoStep(0xFFB4F030, 0xFF9AD43C, 0xFF7CB81A, 0xFF5C8C14, d));
        sl.addState(new int[] {}, selected
            ? twoStep(0xFF9FE124, 0xFF8ABC32, 0xFF6BA50F, 0xFF4D790E, d)
            : edged(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x8044464A, 0x80202224, 0x80020202 }), d));
        return sl;
    }

    private static Drawable twoStep(int a0, int a1, int b0, int b1, float d) {
        GradientDrawable top = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { a0, a1 });
        GradientDrawable bot = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { b0, b1 });
        LayerDrawable ld = new LayerDrawable(new Drawable[] { bot, top });
        ld.setLayerInset(1, 0, 0, 0, (int) (27 * d));
        return edged(ld, d);
    }

    /** 1px dark separator on the right edge + 1px top catch-light, like the stock 9-patch. */
    private static Drawable edged(Drawable body, float d) {
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0xC0000000);
        GradientDrawable hi = new GradientDrawable();
        hi.setColor(0x40FFFFFF);
        LayerDrawable ld = new LayerDrawable(new Drawable[] { edge, body, hi });
        ld.setLayerInset(1, 0, 0, 1, 0);
        ld.setLayerInset(2, 0, 0, 1, (int) (54 * d));
        return ld;
    }

    private static Drawable makeSmallButton(float d) {
        GradientDrawable rest = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF414346, 0xFF222324, 0xFF0A0B0C });
        rest.setCornerRadius(4f * d);
        rest.setStroke(1, 0xFF64676B);
        GradientDrawable pressed = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFFB9EF39, 0xFF8FC419, 0xFF649016 });
        pressed.setCornerRadius(4f * d);
        pressed.setStroke(1, 0xFF64676B);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_pressed }, pressed);
        sl.addState(new int[] {}, rest);
        return sl;
    }

    private static Drawable makeCellSelector(float d) {
        GradientDrawable pressed = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xC09FE124, 0xC06BA50F });
        pressed.setCornerRadius(6f * d);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_pressed }, pressed);
        sl.addState(new int[] {}, new ColorDrawable(0));
        return sl;
    }

    /** Dark woven-mesh texture tile (HTC common_app_bkg look), generated procedurally. */
    private BitmapDrawable makeMesh(float d) {
        if (sMesh == null || sMesh.isRecycled()) {
            // Own 8x8 twill: a 1px diagonal thread every 4px plus a faint counter-diagonal,
            // giving the dark textured-carbon feel of HTC chrome without reusing its tile.
            int u = Math.max(1, Math.round(d));
            int n = 8;
            sMesh = Bitmap.createBitmap(n * u, n * u, Bitmap.Config.ARGB_8888);
            sMesh.eraseColor(0xFF050505);
            Canvas c = new Canvas(sMesh);
            Paint p = new Paint();
            for (int i = 0; i < n; i++) {
                p.setColor(0xFF3A3A3A);
                c.drawRect(i * u, (i % 4) * u, (i + 1) * u, (i % 4 + 1) * u, p);
                c.drawRect(i * u, (i % 4 + 4) * u, (i + 1) * u, (i % 4 + 5) * u, p);
                p.setColor(0xFF1C1C1C);
                int j = (n - 1 - i) % n;
                c.drawRect(i * u, j * u, (i + 1) * u, (j + 1) * u, p);
            }
        }
        BitmapDrawable bd = new BitmapDrawable(getResources(), sMesh);
        bd.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        return bd;
    }

    /** White carousel tab glyphs: 0 = grid, 1 = star, 2 = download arrow into tray. */
    private Drawable makeTabGlyph(int idx, float d) {
        int s = Math.round(24 * d);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int pass = 0; pass < 2; pass++) {
            float o = pass == 0 ? 1f * d : 0f;
            p.setColor(pass == 0 ? 0x99000000 : 0xFFFFFFFF);
            if (idx == 0) {
                float cell = 4f * d, gap = 2f * d, total = 3f * cell + 2f * gap;
                float l = (s - total) * 0.5f + o;
                for (int r = 0; r < 3; r++) {
                    for (int k = 0; k < 3; k++) {
                        float x = l + k * (cell + gap), y = l + r * (cell + gap);
                        c.drawRect(x, y, x + cell, y + cell, p);
                    }
                }
            } else if (idx == 1) {
                Path star = new Path();
                float cx = s * 0.5f + o, cy = s * 0.53f + o, ro = 10f * d, ri = 4.2f * d;
                for (int k = 0; k < 10; k++) {
                    double a = -Math.PI / 2 + k * Math.PI / 5;
                    float r = (k % 2 == 0) ? ro : ri;
                    float x = cx + (float) Math.cos(a) * r, y = cy + (float) Math.sin(a) * r;
                    if (k == 0) star.moveTo(x, y);
                    else star.lineTo(x, y);
                }
                star.close();
                c.drawPath(star, p);
            } else {
                float cx = s * 0.5f + o;
                c.drawRect(cx - 2f * d, 3f * d + o, cx + 2f * d, 12f * d + o, p);
                Path head = new Path();
                head.moveTo(cx - 6.5f * d, 11f * d + o);
                head.lineTo(cx + 6.5f * d, 11f * d + o);
                head.lineTo(cx, 17.5f * d + o);
                head.close();
                c.drawPath(head, p);
                c.drawRect(4f * d + o, 19f * d + o, s - 4f * d + o, 21.5f * d + o, p);
            }
        }
        return new BitmapDrawable(getResources(), b);
    }

    public void ensureAppsLoaded() {
        if (!mLoaded && !mLoading) {
            reloadApps();
        }
    }

    public void reloadApps() {
        if (mLoading) {
            return;
        }
        mLoading = true;
        final PackageManager pm = getContext().getPackageManager();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AppEntry> loaded = new ArrayList<AppEntry>();
                Intent query = new Intent(Intent.ACTION_MAIN);
                query.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> list = pm.queryIntentActivities(query, 0);
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        ResolveInfo ri = list.get(i);
                        AppEntry e = new AppEntry();
                        e.label = String.valueOf(ri.loadLabel(pm));
                        e.pkg = ri.activityInfo.packageName;
                        e.cls = ri.activityInfo.name;
                        e.icon = ri.loadIcon(pm);
                        e.isSystem = (ri.activityInfo.applicationInfo != null
                            && (ri.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0);
                        loaded.add(e);
                    }
                }
                Collections.sort(loaded, new Comparator<AppEntry>() {
                    @Override
                    public int compare(AppEntry a, AppEntry b) {
                        return a.label.compareToIgnoreCase(b.label);
                    }
                });
                mUiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        mAllApps.clear();
                        mAllApps.addAll(loaded);
                        mLoaded = true;
                        mLoading = false;
                        filterApps();
                    }
                });
            }
        }).start();
    }

    private void filterApps() {
        mShownApps.clear();
        for (int i = 0; i < mAllApps.size(); i++) {
            AppEntry e = mAllApps.get(i);
            if (mTab == 0) {
                mShownApps.add(e);
            } else if (mTab == 1) {
                if (e.pkg.startsWith("com.n72.sense")
                        || e.pkg.contains("settings")
                        || e.pkg.contains("browser")
                        || e.pkg.contains("gallery")) {
                    mShownApps.add(e);
                }
            } else {
                if (!e.isSystem || e.pkg.startsWith("com.n72.")) {
                    mShownApps.add(e);
                }
            }
        }
        mAdapter.notifyDataSetChanged();
    }

    private final class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return mShownApps.size(); }
        @Override public Object getItem(int pos) { return mShownApps.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            float d = getResources().getDisplayMetrics().density;
            LinearLayout cell = (LinearLayout) convertView;
            if (cell == null) {
                cell = new LinearLayout(getContext());
                cell.setOrientation(VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding((int) (2 * d), (int) (5 * d), (int) (2 * d), 0);
                cell.setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, (int) (91 * d)));
                ImageView iv = new ImageView(getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(iv, new LayoutParams((int) (48 * d), (int) (48 * d)));
                TextView tv = new TextView(getContext());
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(13f);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setShadowLayer(1f, 1f, 1f, 0xFF000000);
                LayoutParams tlp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.topMargin = (int) (4 * d);
                cell.addView(tv, tlp);
            }
            AppEntry e = mShownApps.get(pos);
            ((ImageView) cell.getChildAt(0)).setImageDrawable(e.icon);
            ((TextView) cell.getChildAt(1)).setText(e.label);
            return cell;
        }
    }
}
