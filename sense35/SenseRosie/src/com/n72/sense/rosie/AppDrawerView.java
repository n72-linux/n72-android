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
 * Sense 3.5 App Drawer with live PackageManager query and bottom All / Frequent / Sense tabs.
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
    }

    private final List<AppEntry> mAllApps = new ArrayList<AppEntry>();
    private final List<AppEntry> mShownApps = new ArrayList<AppEntry>();
    private final GridView mGrid;
    private final AppAdapter mAdapter;
    private final Button mTabAll;
    private final Button mTabSense;
    private final Listener mListener;
    private int mTab = 0;

    public AppDrawerView(Context context, Listener listener) {
        super(context);
        mListener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(0xEB0E1117);

        float d = getResources().getDisplayMetrics().density;

        // Top glossy Sense header
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (12 * d), (int) (8 * d), (int) (12 * d), (int) (8 * d));
        GradientDrawable hdrBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF3E4550, 0xFF1A1E24 });
        header.setBackgroundDrawable(hdrBg);

        TextView title = new TextView(context);
        title.setText("All Apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15f);
        LayoutParams tp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, tp);

        Button closeBtn = new Button(context);
        closeBtn.setText("Home");
        closeBtn.setTextSize(11f);
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setBackgroundColor(0xFF38404C);
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mListener != null) mListener.onCloseDrawer();
            }
        });
        header.addView(closeBtn);
        addView(header, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                         ViewGroup.LayoutParams.WRAP_CONTENT));

        mGrid = new GridView(context);
        mGrid.setNumColumns(4);
        mGrid.setVerticalSpacing((int) (10 * d));
        mGrid.setHorizontalSpacing((int) (4 * d));
        mGrid.setPadding((int) (6 * d), (int) (10 * d), (int) (6 * d), (int) (6 * d));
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

        // Bottom Sense 3.5 tabs
        LinearLayout tabBar = new LinearLayout(context);
        tabBar.setOrientation(HORIZONTAL);
        tabBar.setBackgroundColor(0xFF171B22);
        mTabAll = makeTabButton("All", 0);
        mTabSense = makeTabButton("Sense", 1);
        tabBar.addView(mTabAll, new LayoutParams(0, (int) (42 * d), 1f));
        tabBar.addView(mTabSense, new LayoutParams(0, (int) (42 * d), 1f));
        addView(tabBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                         ViewGroup.LayoutParams.WRAP_CONTENT));

        reloadApps();
    }

    private Button makeTabButton(String label, final int idx) {
        Button b = new Button(getContext());
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12.5f);
        b.setBackgroundColor(idx == 0 ? 0xFF4B7A00 : 0xFF1E242E);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                mTab = idx;
                mTabAll.setBackgroundColor(mTab == 0 ? 0xFF4B7A00 : 0xFF1E242E);
                mTabSense.setBackgroundColor(mTab == 1 ? 0xFF4B7A00 : 0xFF1E242E);
                filterApps();
            }
        });
        return b;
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
            if (mTab == 0 || e.pkg.startsWith("com.n72.sense")) {
                mShownApps.add(e);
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
                cell.addView(iv, new LayoutParams((int) (46 * d), (int) (46 * d)));
                TextView tv = new TextView(getContext());
                tv.setTextColor(0xFFF2F5F8);
                tv.setTextSize(11f);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setSingleLine(true);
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
