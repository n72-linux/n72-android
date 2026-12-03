package com.n72.sense.music;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * HTC Sense 3.5 Music Player with Cover-Flow carousel and ALSA MediaPlayer playback.
 */
public final class MusicActivity extends Activity {
    public static final class Track {
        public String title;
        public String artist;
        public String album;
        public String path;
        public Bitmap cachedArt;
    }

    private final List<Track> mTracks = new ArrayList<Track>();
    private final Handler mHandler = new Handler();
    private MediaPlayer mPlayer;
    private int mIndex = 0;
    private boolean mPlaying = false;

    private CoverFlowView mCoverFlow;
    private ListView mListView;
    private TextView mTitleView;
    private TextView mArtistView;
    private TextView mTimeView;
    private SeekBar mSeekBar;
    private Button mPlayBtn;
    private Button mTabNow;
    private Button mTabList;

    private final Runnable mProgressTick = new Runnable() {
        @Override public void run() {
            if (mPlayer != null && mPlaying) {
                try {
                    int pos = mPlayer.getCurrentPosition();
                    int dur = Math.max(1, mPlayer.getDuration());
                    mSeekBar.setMax(dur);
                    mSeekBar.setProgress(pos);
                    mTimeView.setText(fmtMs(pos) + " / " + fmtMs(dur));
                } catch (Exception ignored) {}
                mHandler.postDelayed(this, 500L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A0D12);

        // Sense glossy top header
        TextView hdr = new TextView(this);
        hdr.setText("HTC Sense Music");
        hdr.setTextColor(Color.WHITE);
        hdr.setTextSize(15f);
        hdr.setPadding((int) (12 * d), (int) (10 * d), (int) (12 * d), (int) (10 * d));
        hdr.setBackgroundDrawable(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF3E4550, 0xFF181C22 }));
        root.addView(hdr, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Main stage (CoverFlow OR Track List)
        mCoverFlow = new CoverFlowView(this, new CoverFlowView.Listener() {
            @Override public void onCoverSelected(int index) { selectTrack(index, false); }
            @Override public void onCoverClicked(int index) { selectTrack(index, true); }
        });
        root.addView(mCoverFlow, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mListView = new ListView(this);
        mListView.setVisibility(View.GONE);
        mListView.setBackgroundColor(0xFF10141B);
        root.addView(mListView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Track metadata + SeekBar + Transport Controls
        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.VERTICAL);
        ctrl.setBackgroundColor(0xFF141820);
        ctrl.setPadding((int) (12 * d), (int) (8 * d), (int) (12 * d), (int) (8 * d));

        mTitleView = new TextView(this);
        mTitleView.setTextColor(Color.WHITE);
        mTitleView.setTextSize(15f);
        mTitleView.setGravity(Gravity.CENTER_HORIZONTAL);
        mTitleView.setSingleLine(true);
        ctrl.addView(mTitleView);

        mArtistView = new TextView(this);
        mArtistView.setTextColor(0xFFA8B2BE);
        mArtistView.setTextSize(12f);
        mArtistView.setGravity(Gravity.CENTER_HORIZONTAL);
        mArtistView.setSingleLine(true);
        ctrl.addView(mArtistView);

        mSeekBar = new SeekBar(this);
        GradientDrawable trackGd = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xFF1A1E24, 0xFF2E343C });
        trackGd.setCornerRadius(4f * d);
        GradientDrawable fillGd = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xFF9AE824, 0xFF7FB118, 0xFF4B7A00 });
        fillGd.setCornerRadius(4f * d);
        LayerDrawable ld = new LayerDrawable(new Drawable[] {
            trackGd,
            new ClipDrawable(fillGd, Gravity.LEFT, ClipDrawable.HORIZONTAL)
        });
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        mSeekBar.setProgressDrawable(ld);
        mSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                if (fromUser && mPlayer != null) mPlayer.seekTo(prog);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        ctrl.addView(mSeekBar);

        mTimeView = new TextView(this);
        mTimeView.setText("0:00 / 0:00");
        mTimeView.setTextColor(0xFF8C96A2);
        mTimeView.setTextSize(10.5f);
        mTimeView.setGravity(Gravity.RIGHT);
        ctrl.addView(mTimeView);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER);
        Button prev = makeCtrlBtn("<< Prev", d);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stepTrack(-1); }
        });
        mPlayBtn = makeCtrlBtn("Play", d);
        mPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { togglePlay(); }
        });
        Button next = makeCtrlBtn("Next >>", d);
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stepTrack(1); }
        });
        btns.addView(prev, new LinearLayout.LayoutParams(0, (int) (41 * d), 1f));
        View div1 = new View(this);
        div1.setBackgroundColor(0xFF3A404A);
        btns.addView(div1, new LinearLayout.LayoutParams(2, (int) (41 * d)));
        btns.addView(mPlayBtn, new LinearLayout.LayoutParams(0, (int) (41 * d), 1.2f));
        View div2 = new View(this);
        div2.setBackgroundColor(0xFF3A404A);
        btns.addView(div2, new LinearLayout.LayoutParams(2, (int) (41 * d)));
        btns.addView(next, new LinearLayout.LayoutParams(0, (int) (41 * d), 1f));
        ctrl.addView(btns);
        root.addView(ctrl);

        // Bottom Sense tabs
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        mTabNow = makeTab("Now Playing", 0, d);
        mTabList = makeTab("Songs", 1, d);
        tabs.addView(mTabNow, new LinearLayout.LayoutParams(0, (int) (40 * d), 1f));
        tabs.addView(mTabList, new LinearLayout.LayoutParams(0, (int) (40 * d), 1f));
        root.addView(tabs);

        setContentView(root);
        scanTracks();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mHandler.removeCallbacks(mProgressTick);
        if (mPlayer != null) {
            try { mPlayer.release(); } catch (Exception ignored) {}
            mPlayer = null;
        }
    }

    private Button makeCtrlBtn(String label, float d) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12.5f);
        GradientDrawable gd = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { 0xFF424852, 0xFF1C2026 });
        gd.setStroke(1, 0x5588909C);
        b.setBackgroundDrawable(gd);
        return b;
    }

    private Button makeTab(String label, final int tab, float d) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12.5f);
        b.setBackgroundColor(tab == 0 ? 0xFF7FB118 : 0xFF1A1F28);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean showList = (tab == 1);
                mCoverFlow.setVisibility(showList ? View.GONE : View.VISIBLE);
                mListView.setVisibility(showList ? View.VISIBLE : View.GONE);
                mTabNow.setBackgroundColor(!showList ? 0xFF7FB118 : 0xFF1A1F28);
                mTabList.setBackgroundColor(showList ? 0xFF7FB118 : 0xFF1A1F28);
            }
        });
        return b;
    }

    private void scanTracks() {
        mTracks.clear();
        Cursor cur = null;
        try {
            cur = getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[] {
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.DATA
                },
                MediaStore.Audio.Media.IS_MUSIC + "!=0",
                null,
                MediaStore.Audio.Media.TITLE + " ASC");
            if (cur != null) {
                while (cur.moveToNext()) {
                    Track t = new Track();
                    t.title = cur.getString(0);
                    t.artist = cur.getString(1);
                    t.album = cur.getString(2);
                    t.path = cur.getString(3);
                    mTracks.add(t);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }

        if (mTracks.isEmpty()) {
            scanDirectory(new File("/sdcard/Music"));
        }

        if (mTracks.isEmpty()) {
            // Demo placeholder albums so Cover-Flow looks rich on first boot
            String[][] demos = {
                { "Sense 3.5 Demo Track", "HTC Audio", "Sense Classic" },
                { "PowerVR MBX Groove", "n72 Linux", "Gingerbread" },
                { "iPod Touch 2G", "S5L8720 CS42L58", "ALSA Direct" },
            };
            for (int i = 0; i < demos.length; i++) {
                Track t = new Track();
                t.title = demos[i][0];
                t.artist = demos[i][1];
                t.album = demos[i][2];
                t.path = null;
                mTracks.add(t);
            }
        }

        mCoverFlow.setTracks(mTracks);
        String[] labels = new String[mTracks.size()];
        for (int i = 0; i < mTracks.size(); i++) {
            labels[i] = mTracks.get(i).title + " - " + mTracks.get(i).artist;
        }
        mListView.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels));
        mListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                selectTrack(pos, true);
                mCoverFlow.setSelectedIndex(pos);
            }
        });
        selectTrack(0, false);
    }

    private void scanDirectory(File dir) {
        if (!dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f.isDirectory()) {
                scanDirectory(f);
            } else {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.endsWith(".mp3") || n.endsWith(".ogg") || n.endsWith(".m4a")
                        || n.endsWith(".wav") || n.endsWith(".aac") || n.endsWith(".flac")) {
                    Track t = new Track();
                    t.title = f.getName();
                    t.artist = "Local Music";
                    t.album = dir.getName();
                    t.path = f.getAbsolutePath();
                    mTracks.add(t);
                }
            }
        }
    }

    private void selectTrack(int idx, boolean autoPlay) {
        if (mTracks.isEmpty()) return;
        mIndex = Math.max(0, Math.min(mTracks.size() - 1, idx));
        Track t = mTracks.get(mIndex);
        mTitleView.setText(t.title);
        mArtistView.setText(t.artist + " \u00B7 " + t.album);

        Intent bcast = new Intent("com.n72.sense.music.META_CHANGED");
        bcast.putExtra("title", t.title);
        bcast.putExtra("artist", t.artist);
        sendBroadcast(bcast);

        if (autoPlay) startPlayback(t);
    }

    private void startPlayback(Track t) {
        mHandler.removeCallbacks(mProgressTick);
        if (mPlayer != null) {
            try { mPlayer.release(); } catch (Exception ignored) {}
            mPlayer = null;
        }
        if (t.path == null) {
            Toast.makeText(this, "Place audio files in /sdcard/Music", Toast.LENGTH_SHORT).show();
            mPlaying = false;
            mPlayBtn.setText("Play");
            return;
        }
        try {
            mPlayer = new MediaPlayer();
            mPlayer.setDataSource(t.path);
            mPlayer.prepare();
            mPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer mp) { stepTrack(1); }
            });
            mPlayer.start();
            mPlaying = true;
            mPlayBtn.setText("Pause");
            mHandler.post(mProgressTick);
        } catch (Exception e) {
            Toast.makeText(this, "Playback error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            mPlaying = false;
            mPlayBtn.setText("Play");
        }
    }

    private void togglePlay() {
        if (mTracks.isEmpty()) return;
        if (mPlayer == null) {
            startPlayback(mTracks.get(mIndex));
            return;
        }
        if (mPlaying) {
            mPlayer.pause();
            mPlaying = false;
            mPlayBtn.setText("Play");
            mHandler.removeCallbacks(mProgressTick);
        } else {
            mPlayer.start();
            mPlaying = true;
            mPlayBtn.setText("Pause");
            mHandler.post(mProgressTick);
        }
    }

    private void stepTrack(int delta) {
        if (mTracks.isEmpty()) return;
        int next = (mIndex + delta + mTracks.size()) % mTracks.size();
        mCoverFlow.setSelectedIndex(next);
        selectTrack(next, true);
    }

    private static String fmtMs(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        return (totalSec / 60) + ":" + String.format(Locale.US, "%02d", totalSec % 60);
    }
}
