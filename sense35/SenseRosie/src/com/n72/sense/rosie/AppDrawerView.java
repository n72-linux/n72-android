package com.n72.sense.rosie;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
 * Sense 3.5 App Drawer matched to Pico HVGA RE (`all_apps_tab_view.xml`):
 * - #FF191919 window background, 48dp brushed dark Sense header
 * - 4-column grid, bottom 50dp 3-tab Carousel bar (All | Frequent | Downloaded) with #FF7FB118 accent.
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

    private final List<AppEntry> mAllApps = new ArrayList<AppEntry>();
    private final List<AppEntry> mShownApps = new ArrayList<AppEntry>();
    private final GridView mGrid;
    private final AppAdapter mAdapter;
    private final Button[] mTabs = new Button[3];
    private final Listener mListener;
    private int mTab = 0;

    public AppDrawerView(Context context, Listener listener) {
        super(context);
        mListener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(0xF5191919);

        float d = getResources().getDisplayMetrics().density;

        // Top glossy Sense header (RE: #4E5560 -> #1E2228)
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (12 * d), (int) (6 * d), (int) (10 * d), (int) (6 * d));
        GradientDrawable hdrBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF5A616C, 0xFF333840, 0xFF1A1D22 });
        header.setBackgroundDrawable(hdrBg);

        TextView title = new TextView(context);
        title.setText("All apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16f);
        title.setShadowLayer(1.2f, 0f, -1f, 0xFF000000);
        header.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button closeBtn = new Button(context);
        closeBtn.setText("Home");
        closeBtn.setTextSize(11.5f);
        closeBtn.setTextColor(Color.WHITE);
        GradientDrawable btnBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF5E6672, 0xFF282D34 });
        btnBg.setCornerRadius(4f * d);
        btnBg.setStroke(1, 0x99A4ACB8);
        GradientDrawable btnPressed = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFFA2EA28, 0xFF7FB118 });
        btnPressed.setCornerRadius(4f * d);
        btnPressed.setStroke(1, 0xFFD0F7A7);
        android.graphics.drawable.StateListDrawable btnSel = new android.graphics.drawable.StateListDrawable();
        btnSel.addState(new int[] { android.R.attr.state_pressed }, btnPressed);
        btnSel.addState(new int[] {}, btnBg);
        closeBtn.setBackgroundDrawable(btnSel);
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (mListener != null) mListener.onCloseDrawer();
            }
        });
        header.addView(closeBtn, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) (32 * d)));
        addView(header, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (46 * d)));

        View sep = new View(context);
        sep.setBackgroundColor(0xFF000000);
        addView(sep, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        mGrid = new GridView(context);
        mGrid.setNumColumns(4);
        mGrid.setVerticalSpacing((int) (6 * d));
        mGrid.setHorizontalSpacing((int) (2 * d));
        mGrid.setPadding((int) (4 * d), (int) (6 * d), (int) (4 * d), (int) (6 * d));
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

        // Bottom Sense 3.5 Carousel 3-tab strip: All | Frequent | Downloaded
        LinearLayout tabBar = new LinearLayout(context);
        tabBar.setOrientation(HORIZONTAL);
        tabBar.setBackgroundColor(0xFF0E1014);
        String[] labels = { "All", "Frequent", "Downloaded" };
        for (int i = 0; i < 3; i++) {
            mTabs[i] = makeTabButton(labels[i], i, d);
            tabBar.addView(mTabs[i], new LayoutParams(0, (int) (48 * d), 1f));
        }
        updateTabStyles();
        addView(tabBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        reloadApps();
    }

    private Button makeTabButton(String label, final int idx, float d) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setSingleLine(true);
        b.setPadding((int) (2 * d), (int) (4 * d), (int) (2 * d), (int) (4 * d));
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
            boolean active = (i == mTab);
            GradientDrawable topAccent = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                active ? new int[] { 0xFFD0F7A7, 0xFF7FB118 }
                       : new int[] { 0x20FFFFFF, 0x00FFFFFF });
            GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                active ? new int[] { 0xFF525862, 0xFF282C34 }
                       : new int[] { 0xFF2A2F36, 0xFF13161A });
            base.setStroke(1, active ? 0xFF7FB118 : 0xFF080A0D);
            android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[] { base, topAccent });
            ld.setLayerInset(1, 0, 0, 0, 44);
            mTabs[i].setBackgroundDrawable(ld);
            mTabs[i].setTextColor(active ? 0xFFFFFFFF : 0xFFB8C0C8);
        }
    }

    public void reloadApps() {
        mAllApps.clear();
        PackageManager pm = getContext().getPackageManager();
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
                mAllApps.add(e);
            }
        }
        Collections.sort(mAllApps, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        filterApps();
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
                cell.setPadding((int) (2 * d), (int) (4 * d), (int) (2 * d), (int) (4 * d));
                ImageView iv = new ImageView(getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(iv, new LayoutParams((int) (48 * d), (int) (48 * d)));
                TextView tv = new TextView(getContext());
                tv.setTextColor(0xFFF2F5F8);
                tv.setTextSize(11.5f);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setSingleLine(true);
                tv.setShadowLayer(1f, 1f, 1f, 0xFF000000);
                cell.addView(tv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                  ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            AppEntry e = mShownApps.get(pos);
            ((ImageView) cell.getChildAt(0)).setImageDrawable(e.icon);
            ((TextView) cell.getChildAt(1)).setText(e.label);
            return cell;
        }
    }
}
