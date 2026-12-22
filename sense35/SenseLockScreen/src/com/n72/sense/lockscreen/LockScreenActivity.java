package com.n72.sense.lockscreen;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * Sense 3.5 Drag-Ring Lockscreen Activity.
 */
public final class LockScreenActivity extends Activity {
    private RingLockView mRingView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                           | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);

        startService(new Intent(this, LockService.class));

        mRingView = new RingLockView(this, new RingLockView.Callback() {
            @Override
            public void onUnlock(int shortcutIndex) {
                launchTarget(shortcutIndex);
                finish();
            }
        });
        setContentView(mRingView);
    }

    @Override
    protected void onDestroy() {
        if (mRingView != null) {
            mRingView.recycleArtwork();
            mRingView = null;
        }
        super.onDestroy();
        System.gc();
    }

    private void launchTarget(int idx) {
        if (idx == 0) {
            tryStart(new Intent().setComponent(new ComponentName(
                "com.n72.sense.music", "com.n72.sense.music.MusicActivity")));
        } else if (idx == 1) {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setType("image/*");
            tryStart(i);
        } else if (idx == 2) {
            tryStart(new Intent("android.intent.action.WEB_SEARCH"));
        } else if (idx == 3) {
            tryStart(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void tryStart(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Target not installed", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onBackPressed() {
        // Require ring drag (Home key still escapes if needed during bring-up)
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
