package com.n72.sense.rosie;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Main HTC Sense 3.5 Rosie Home Activity for iPod touch 2G (n72).
 */
public final class RosieActivity extends Activity {
    private static final String PREFS = "sense35_prefs";
    private static final String KEY_THEME = "theme";
    private static final String KEY_SOFT_NAV = "soft_nav";

    private BokehBackgroundView mBokeh;
    private WorkspaceView mWorkspace;
    private RosieDockView mDock;
    private AppDrawerView mDrawer;
    private LeapOverviewView mLeap;
    private CarouselOverlayView mCarousel;
    private PageTrackView mPageTrack;
    private LinearLayout mSoftNavBar;

    private final BroadcastReceiver mMusicReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if ("com.n72.sense.music.META_CHANGED".equals(intent.getAction())) {
                String title = intent.getStringExtra("title");
                String artist = intent.getStringExtra("artist");
                if (mWorkspace != null) mWorkspace.updateNowPlaying(title, artist);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        float d = getResources().getDisplayMetrics().density;

        FrameLayout root = new FrameLayout(this);

        // 1. Animated Sense Bokeh backdrop
        mBokeh = new BokehBackgroundView(this);
        mBokeh.setTheme(sp.getInt(KEY_THEME, BokehBackgroundView.THEME_SPECTRUM));
        root.addView(mBokeh, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Main Home Chrome (Workspace + Page Dots + Curved Rosie Dock)
        LinearLayout homeLayer = new LinearLayout(this);
        homeLayer.setOrientation(LinearLayout.VERTICAL);

        mWorkspace = new WorkspaceView(this, new WorkspaceView.Listener() {
            @Override
            public void onScrollProgress(float norm0to1) {
                mBokeh.setParallax(norm0to1);
                if (mPageTrack != null) mPageTrack.showWithProgress(norm0to1);
            }
            @Override
            public void onPageChanged(int page) {
                if (mPageTrack != null) mPageTrack.showWithProgress(page / 4f);
            }
            @Override
            public void onFastFlick(float velocityX) {
                openCarousel(-(velocityX / 320f) * 140f);
            }
            @Override
            public void onPinchIn() {
                openLeapOverview();
            }
            @Override
            public void onOpenCarousel() {
                openCarousel(180f);
            }
            @Override
            public void onOpenLockscreen() {
                launchSenseLockscreen();
            }
            @Override
            public void onOpenMusic() {
                launchSenseMusic();
            }
        });
        homeLayer.addView(mWorkspace, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Sense 3.5 page scroll track (auto-hides when idle, appears during swipe)
        mPageTrack = new PageTrackView(this);
        homeLayer.addView(mPageTrack, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (int) (7 * d)));

        // Iconic Curved Metallic Rosie Dock (52dp height)
        mDock = new RosieDockView(this);
        mDock.setListener(new RosieDockView.Listener() {
            @Override public void onAppsClicked() { openDrawer(); }
            @Override public void onCenterClicked() { launchSenseMusic(); }
            @Override public void onPersonalizeClicked() { showPersonalizeDialog(); }
        });
        homeLayer.addView(mDock, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (int) (52 * d)));

        // Optional compact Soft Back/Menu pill for single-button convenience
        mSoftNavBar = new LinearLayout(this);
        mSoftNavBar.setOrientation(LinearLayout.HORIZONTAL);
        mSoftNavBar.setBackgroundColor(0xDD0E1117);
        mSoftNavBar.setGravity(Gravity.CENTER);
        mSoftNavBar.setVisibility(sp.getBoolean(KEY_SOFT_NAV, false) ? View.VISIBLE : View.GONE);
        Button bBack = makeNavPill("Back");
        bBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onBackPressed(); }
        });
        Button bMenu = makeNavPill("Menu");
        bMenu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPersonalizeDialog(); }
        });
        Button bLeap = makeNavPill("Leap");
        bLeap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openLeapOverview(); }
        });
        mSoftNavBar.addView(bBack, new LinearLayout.LayoutParams(0, (int) (26 * d), 1f));
        mSoftNavBar.addView(bLeap, new LinearLayout.LayoutParams(0, (int) (26 * d), 1f));
        mSoftNavBar.addView(bMenu, new LinearLayout.LayoutParams(0, (int) (26 * d), 1f));
        homeLayer.addView(mSoftNavBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(homeLayer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Sense Leap Overview overlay
        mLeap = new LeapOverviewView(this, new LeapOverviewView.Callback() {
            @Override
            public void onLeapPagePicked(int pageIndex) {
                mLeap.setVisibility(View.GONE);
                mWorkspace.jumpToPageImmediate(pageIndex);
            }
            @Override
            public void onLeapDismissed() {
                mLeap.setVisibility(View.GONE);
            }
        });
        mLeap.setVisibility(View.GONE);
        root.addView(mLeap, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. GLES 1.1 3D Spinning Carousel overlay
        mCarousel = new CarouselOverlayView(this, new CarouselOverlayView.Callback() {
            @Override
            public void onCarouselSettled(int pageIndex) {
                mCarousel.hideAndRelease();
                mWorkspace.jumpToPageImmediate(pageIndex);
            }
        });
        mCarousel.setVisibility(View.GONE);
        root.addView(mCarousel, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 5. Sense App Drawer overlay
        mDrawer = new AppDrawerView(this, new AppDrawerView.Listener() {
            @Override public void onAppLaunched() { mDrawer.setVisibility(View.GONE); }
            @Override public void onCloseDrawer() { mDrawer.setVisibility(View.GONE); }
        });
        mDrawer.setVisibility(View.GONE);
        root.addView(mDrawer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        registerReceiver(mMusicReceiver, new IntentFilter("com.n72.sense.music.META_CHANGED"));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(mMusicReceiver); } catch (Exception ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mWorkspace != null) mWorkspace.refreshHardwareStatus();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (mDrawer.getVisibility() == View.VISIBLE) {
            mDrawer.setVisibility(View.GONE);
            return;
        }
        if (mCarousel.getVisibility() == View.VISIBLE) {
            mCarousel.hideAndRelease();
            return;
        }
        if (mLeap.getVisibility() == View.VISIBLE) {
            mLeap.setVisibility(View.GONE);
            return;
        }
        if (mWorkspace.getCurrentPage() == 2) {
            openLeapOverview();
        } else {
            mWorkspace.snapToPage(2);
        }
    }

    @Override
    public void onBackPressed() {
        if (mDrawer.getVisibility() == View.VISIBLE) {
            mDrawer.setVisibility(View.GONE);
        } else if (mCarousel.getVisibility() == View.VISIBLE) {
            mCarousel.hideAndRelease();
        } else if (mLeap.getVisibility() == View.VISIBLE) {
            mLeap.setVisibility(View.GONE);
        } else if (mWorkspace.getCurrentPage() != 2) {
            mWorkspace.snapToPage(2);
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showPersonalizeDialog();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private Button makeNavPill(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(0xFFDCE2EA);
        b.setTextSize(10.5f);
        b.setBackgroundColor(0xFF1A1E26);
        b.setPadding(0, 0, 0, 0);
        return b;
    }

    private static final class PageTrackView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private float mProg = 0.5f;
        private boolean mVisibleTrack = false;
        private final Runnable mHideRun = new Runnable() {
            @Override public void run() {
                mVisibleTrack = false;
                invalidate();
            }
        };

        PageTrackView(Context ctx) { super(ctx); }

        void showWithProgress(float norm0to1) {
            mProg = Math.max(0f, Math.min(1f, norm0to1));
            mVisibleTrack = true;
            removeCallbacks(mHideRun);
            postDelayed(mHideRun, 650L);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!mVisibleTrack) return;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = getResources().getDisplayMetrics().density;
            float trackW = Math.min(w - 24f * d, 250f * d);
            float trackH = Math.max(2f, 3f * d);
            float tx = (w - trackW) * 0.5f;
            float ty = (h - trackH) * 0.5f;

            mPaint.setColor(0x48000000);
            mRect.set(tx, ty, tx + trackW, ty + trackH);
            canvas.drawRoundRect(mRect, trackH * 0.5f, trackH * 0.5f, mPaint);

            float thumbW = Math.min(trackW * 0.35f, 26f * d);
            float thumbX = tx + (trackW - thumbW) * mProg;
            mPaint.setColor(0xE8FFFFFF);
            mRect.set(thumbX, ty, thumbX + thumbW, ty + trackH);
            canvas.drawRoundRect(mRect, trackH * 0.5f, trackH * 0.5f, mPaint);
        }
    }

    private void openDrawer() {
        mDrawer.reloadApps();
        mDrawer.setVisibility(View.VISIBLE);
    }

    private void openLeapOverview() {
        Bitmap[] thumbs = mWorkspace.capturePanelThumbnails(160, 240);
        mLeap.show(thumbs, mWorkspace.getCurrentPage());
    }

    private void openCarousel(float velDeg) {
        Bitmap[] tex = mWorkspace.capturePanelThumbnails(256, 512);
        mCarousel.showWithPanels(tex, mWorkspace.getCurrentPage(), velDeg);
    }

    private void launchSenseMusic() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.n72.sense.music",
                "com.n72.sense.music.MusicActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "SenseMusic.apk not installed", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchSenseLockscreen() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.n72.sense.lockscreen",
                "com.n72.sense.lockscreen.LockScreenActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "SenseLockScreen.apk not installed", Toast.LENGTH_SHORT).show();
        }
    }

    private void showPersonalizeDialog() {
        final String[] items = {
            "Scene: Spectrum Bokeh",
            "Scene: Charcoal Slate",
            "Scene: Sense Emerald",
            "Spin 3D Carousel (GLES 1.1)",
            "Sense Leap Overview",
            "Preview Drag-Ring Lockscreen",
            "Toggle Soft Back/Menu Bar",
            "System Settings"
        };
        new AlertDialog.Builder(this)
            .setTitle("Personalize HTC Sense 3.5")
            .setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                    if (which == 0) {
                        mBokeh.setTheme(BokehBackgroundView.THEME_SPECTRUM);
                        sp.edit().putInt(KEY_THEME, BokehBackgroundView.THEME_SPECTRUM).commit();
                    } else if (which == 1) {
                        mBokeh.setTheme(BokehBackgroundView.THEME_CHARCOAL);
                        sp.edit().putInt(KEY_THEME, BokehBackgroundView.THEME_CHARCOAL).commit();
                    } else if (which == 2) {
                        mBokeh.setTheme(BokehBackgroundView.THEME_EMERALD);
                        sp.edit().putInt(KEY_THEME, BokehBackgroundView.THEME_EMERALD).commit();
                    } else if (which == 3) {
                        openCarousel(210f);
                    } else if (which == 4) {
                        openLeapOverview();
                    } else if (which == 5) {
                        launchSenseLockscreen();
                    } else if (which == 6) {
                        boolean show = mSoftNavBar.getVisibility() != View.VISIBLE;
                        mSoftNavBar.setVisibility(show ? View.VISIBLE : View.GONE);
                        sp.edit().putBoolean(KEY_SOFT_NAV, show).commit();
                    } else if (which == 7) {
                        try {
                            startActivity(new Intent(Settings.ACTION_SETTINGS));
                        } catch (Exception ignored) {}
                    }
                }
            })
            .show();
    }
}
