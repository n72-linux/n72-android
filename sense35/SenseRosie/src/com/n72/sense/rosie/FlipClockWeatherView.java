package com.n72.sense.rosie;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * HTC Sense 3.5 4x2 Flip Clock & Weather Widget tailored to Pico HVGA RE measurements:
 * - Translucent dark brushed metallic housing (clock_add_weather_base: #B3D4D4D4->#B3191919->#B34D4D4D)
 * - Stacked 3D layered split-flap cards (#FFF0F0F0->#FFE2E2E2 / #FFFFFFFF->#FFDADADA)
 * - 350ms linear split-flap fold animation matching HtcDigitalClock42View
 * - Soft volumetric sunlit 3D weather emblem (common_m_weather_03 aesthetic, zero hard seams)
 */
public final class FlipClockWeatherView extends View {
    public static final int COND_CLOUDY = 0;
    public static final int COND_SUNNY  = 1;
    public static final int COND_RAIN   = 2;
    public static final int COND_CLEAR_NIGHT = 3;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Handler mHandler = new Handler();

    private String mPrevHour = "", mPrevMin = "";
    private String mCurHour = "12", mCurMin = "00", mAmPm = "PM";
    private String mDateStr = "Thu, Dec 3";
    private String mCity = "Cupertino";
    private String mCondition = "Mostly Cloudy";
    private String mTemp = "15\u00B0";
    private String mHighLow = "H:18\u00B0 L:11\u00B0";
    private int mCondKind = COND_CLOUDY;

    private float mFlipHourProg = 1f;
    private float mFlipMinProg = 1f;
    private long mAnimStartMs = 0L;
    private static final long FLIP_DURATION_MS = 350L;

    private Bitmap mWeatherBmp;
    private int mWeatherBmpCond = -1;
    private int mWeatherBmpSize = 0;

    private Bitmap mHousingBmp;
    private int mHousingW = 0, mHousingH = 0;

    private final Runnable mTick = new Runnable() {
        @Override public void run() {
            updateClockState(false);
            mHandler.postDelayed(this, 1000L);
        }
    };

    private final Runnable mAnimStep = new Runnable() {
        @Override public void run() {
            long elapsed = System.currentTimeMillis() - mAnimStartMs;
            float p = Math.min(1f, Math.max(0f, elapsed / (float) FLIP_DURATION_MS));
            boolean again = (p < 1f);
            if (mFlipHourProg < 1f) mFlipHourProg = p;
            if (mFlipMinProg < 1f) mFlipMinProg = p;
            invalidate();
            if (again) mHandler.postDelayed(this, 16L);
        }
    };

    public FlipClockWeatherView(Context context) {
        super(context);
        updateClockState(true);
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                triggerFlipDemo();
                fetchLiveWeatherAsync();
            }
        });
        setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                try {
                    getContext().startActivity(new Intent("android.intent.action.SET_ALARM")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable t) {
                    triggerFlipDemo();
                }
                return true;
            }
        });
        mHandler.postDelayed(new Runnable() {
            @Override public void run() { fetchLiveWeatherAsync(); }
        }, 2500L);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mHandler.postDelayed(mTick, 1000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mHandler.removeCallbacks(mTick);
        mHandler.removeCallbacks(mAnimStep);
    }

    public void triggerFlipDemo() {
        mPrevHour = mCurHour;
        mPrevMin = mCurMin;
        mFlipHourProg = 0f;
        mFlipMinProg = 0f;
        mAnimStartMs = System.currentTimeMillis();
        mHandler.removeCallbacks(mAnimStep);
        mHandler.post(mAnimStep);
    }

    public void cycleWeatherCondition() {
        mCondKind = (mCondKind + 1) % 4;
        if (mCondKind == COND_SUNNY) { mCondition = "Sunny"; mTemp = "22\u00B0"; mHighLow = "H:24\u00B0 L:13\u00B0"; }
        else if (mCondKind == COND_RAIN) { mCondition = "Showers"; mTemp = "13\u00B0"; mHighLow = "H:15\u00B0 L:9\u00B0"; }
        else if (mCondKind == COND_CLEAR_NIGHT) { mCondition = "Clear Night"; mTemp = "11\u00B0"; mHighLow = "H:17\u00B0 L:9\u00B0"; }
        else { mCondition = "Mostly Cloudy"; mTemp = "15\u00B0"; mHighLow = "H:18\u00B0 L:11\u00B0"; }
        if (mWeatherBmp != null) { mWeatherBmp.recycle(); mWeatherBmp = null; }
        invalidate();
    }

    private void updateClockState(boolean immediate) {
        Calendar cal = Calendar.getInstance();
        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hour = is24 ? cal.get(Calendar.HOUR_OF_DAY) : cal.get(Calendar.HOUR);
        if (!is24 && hour == 0) hour = 12;
        String newH = String.valueOf(hour);
        String newM = String.format(Locale.US, "%02d", cal.get(Calendar.MINUTE));
        String newAmPm = is24 ? "" : (cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        String newDate = new SimpleDateFormat("EEE, MMM d", Locale.US).format(cal.getTime());

        boolean animate = false;
        if (!immediate && !newH.equals(mCurHour)) {
            mPrevHour = mCurHour;
            mFlipHourProg = 0f;
            animate = true;
        }
        if (!immediate && !newM.equals(mCurMin)) {
            mPrevMin = mCurMin;
            mFlipMinProg = 0f;
            animate = true;
        }
        mCurHour = newH;
        mCurMin = newM;
        mAmPm = newAmPm;
        mDateStr = newDate;

        if (animate) {
            mAnimStartMs = System.currentTimeMillis();
            mHandler.removeCallbacks(mAnimStep);
            mHandler.post(mAnimStep);
        } else if (immediate) {
            mPrevHour = mCurHour;
            mPrevMin = mCurMin;
            invalidate();
        }
    }

    private void fetchLiveWeatherAsync() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    URL url = new URL("https://wttr.in/?format=j1");
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(4500);
                    conn.setReadTimeout(4500);
                    if (conn.getResponseCode() == 200) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        br.close();

                        JSONObject root = new JSONObject(sb.toString());
                        JSONArray curArr = root.optJSONArray("current_condition");
                        JSONArray areaArr = root.optJSONArray("nearest_area");
                        JSONArray wArr = root.optJSONArray("weather");
                        if (curArr != null && curArr.length() > 0) {
                            JSONObject cur = curArr.getJSONObject(0);
                            final String tc = cur.optString("temp_C", "15") + "\u00B0";
                            String desc = "Cloudy";
                            JSONArray dArr = cur.optJSONArray("weatherDesc");
                            if (dArr != null && dArr.length() > 0) {
                                desc = dArr.getJSONObject(0).optString("value", "Cloudy");
                            }
                            String cityName = "Cupertino";
                            if (areaArr != null && areaArr.length() > 0) {
                                JSONArray an = areaArr.getJSONObject(0).optJSONArray("areaName");
                                if (an != null && an.length() > 0) {
                                    cityName = an.getJSONObject(0).optString("value", cityName);
                                }
                            }
                            String hl = "H:18\u00B0 L:11\u00B0";
                            if (wArr != null && wArr.length() > 0) {
                                JSONObject w0 = wArr.getJSONObject(0);
                                hl = "H:" + w0.optString("maxtempC", "18") + "\u00B0 L:" + w0.optString("mintempC", "11") + "\u00B0";
                            }
                            final String fDesc = desc;
                            final String fCity = cityName;
                            final String fHl = hl;
                            String low = desc.toLowerCase(Locale.US);
                            final int kind = (low.contains("rain") || low.contains("shower") || low.contains("drizzle"))
                                ? COND_RAIN
                                : (low.contains("sun") || low.contains("clear")) ? COND_SUNNY : COND_CLOUDY;
                            mHandler.post(new Runnable() {
                                @Override public void run() {
                                    mTemp = tc;
                                    mCondition = fDesc;
                                    mCity = fCity;
                                    mHighLow = fHl;
                                    mCondKind = kind;
                                    if (mWeatherBmp != null) { mWeatherBmp.recycle(); mWeatherBmp = null; }
                                    invalidate();
                                }
                            });
                        }
                    }
                    conn.disconnect();
                } catch (Throwable ignored) { }
            }
        }).start();
    }

    private Bitmap ensureHousingBitmap(int w, int h, float d) {
        if (mHousingBmp != null && !mHousingBmp.isRecycled() && mHousingW == w && mHousingH == h) {
            return mHousingBmp;
        }
        if (mHousingBmp != null) mHousingBmp.recycle();
        mHousingW = w;
        mHousingH = h;

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // Sense 3.5 clock_add_weather_base: wraps from card upper-mid down through the weather strip
        float baseLeft = Math.round(w * 0.031f); // ~10px on 320px
        float baseRight = w - baseLeft;
        float baseTop = Math.max(18f * d, h * 0.12f);
        float baseBot = h - 4f * d;
        float r = 9f * d;

        p.setColor(0x48000000);
        c.drawRoundRect(new RectF(baseLeft, baseTop + 2f * d, baseRight, baseBot + 3f * d), r, r, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, baseTop, 0, baseBot,
            new int[] { 0xB8989EA6, 0xB8565C64, 0xD022262C, 0xDC16191E, 0xD83A4048 },
            new float[] { 0f, 0.24f, 0.56f, 0.80f, 1f },
            Shader.TileMode.CLAMP));
        RectF housing = new RectF(baseLeft, baseTop, baseRight, baseBot);
        c.drawRoundRect(housing, r, r, p);
        p.setShader(null);

        // Crisp upper specular rim & recessed dark tray edge
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1.1f * d));
        p.setColor(0x88D4D8DE);
        c.drawRoundRect(new RectF(baseLeft + 0.5f, baseTop + 0.5f, baseRight - 0.5f, baseBot - 0.5f), r, r, p);
        p.setStyle(Paint.Style.FILL);

        // Inner dark rounded weather bar well near the bottom
        float trayTop = Math.max(baseTop + 72f * d, baseBot - 52f * d);
        RectF tray = new RectF(baseLeft + 6f * d, trayTop, baseRight - 6f * d, baseBot - 6f * d);
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, tray.top, 0, tray.bottom,
            new int[] { 0xFF282C32, 0xFF181B20, 0xFF22262C },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawRoundRect(tray, 7f * d, 7f * d, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(0x8858606A);
        c.drawRoundRect(tray, 7f * d, 7f * d, p);

        mHousingBmp = bmp;
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;

        // 1) Pre-cached translucent brushed metallic housing + weather bar
        Bitmap hb = ensureHousingBitmap(w, h, d);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(hb, 0f, 0f, mPaint);

        // Exact HVGA 320px proportional geometry from HtcClockWidget RE
        float baseLeft = Math.round(w * 0.031f);
        float baseRight = w - baseLeft;
        float baseBot = h - 4f * d;
        float trayTop = Math.max(Math.max(18f * d, h * 0.12f) + 72f * d, baseBot - 52f * d);
        float trayBot = baseBot - 6f * d;

        float cardPadX = Math.round(w * 0.068f); // centered cards inside housing
        float gap = Math.round(14f * d);
        float cardTop = 4f * d;
        float cardH = Math.min(116f * d, Math.max(76f * d, trayTop - cardTop + 8f * d));
        float cardW = (w - 2f * cardPadX - gap) * 0.5f;

        // 2) Stacked 3D Split-Flap Cards (left hour, right minute)
        drawFlipCard(canvas, cardPadX, cardTop, cardW, cardH, mPrevHour, mCurHour, mFlipHourProg, mAmPm, d);
        drawFlipCard(canvas, cardPadX + cardW + gap, cardTop, cardW, cardH, mPrevMin, mCurMin, mFlipMinProg, "", d);

        // 3) Weather summary text inside dark inner tray (stops clear of overlapping emblem)
        float textLeft = baseLeft + 14f * d;
        float textRight = baseRight - 14f * d;
        float row1Y = trayTop + (trayBot - trayTop) * 0.43f;
        float row2Y = trayTop + (trayBot - trayTop) * 0.80f;

        mTextPaint.setTextAlign(Paint.Align.LEFT);
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(13f * d);
        canvas.drawText(mCity, textLeft, row1Y, mTextPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setColor(0xFFD0D6DE);
        mTextPaint.setTextSize(10f * d);
        canvas.drawText(mCondition + " \u00B7 " + mDateStr, textLeft, row2Y, mTextPaint);

        mTextPaint.setTextAlign(Paint.Align.RIGHT);
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(14f * d);
        canvas.drawText(mTemp, textRight, row1Y, mTextPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setColor(0xFFB8C0CA);
        mTextPaint.setTextSize(9.5f * d);
        canvas.drawText(mHighLow, textRight, row2Y, mTextPaint);

        // 4) Soft volumetric 3D weather emblem centered at bottom of flip cards / tray seam (sun_margin_left=105/320)
        int iconSize = Math.round(92f * d);
        Bitmap wb = ensureWeatherBitmap(iconSize);
        float wx = w * 0.50f - iconSize * 0.42f;
        float wy = trayTop - iconSize * 0.72f;
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(wb, wx, wy, mPaint);
    }

    private void drawFlipCard(Canvas canvas, float x, float y, float w, float h,
                              String prevText, String curText, float prog, String tag, float d) {
        float r = 8.5f * d;

        // Ambient cast shadow & stacked bottom/top paper pages (matching weather_clock_tab)
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(null);
        mPaint.setColor(0x52000000);
        canvas.drawRoundRect(new RectF(x + 1f * d, y + 3.5f * d, x + w + 1f * d, y + h + 4.5f * d), r, r, mPaint);

        // Bottom & top subtle stacked sheet rims
        mPaint.setColor(0xFFB0B6BE);
        canvas.drawRoundRect(new RectF(x, y + 2.5f * d, x + w, y + h + 2.5f * d), r, r, mPaint);
        mPaint.setColor(0xFFD0D5DC);
        canvas.drawRoundRect(new RectF(x, y - 1.5f * d, x + w, y + h + 1.2f * d), r, r, mPaint);

        // Upper flap background (#FFF0F0F0 top highlight #FFFCFCFC -> #FFE2E2E2 at hinge)
        mRect.set(x, y, x + w, y + h);
        canvas.save();
        canvas.clipRect(x - 1f, y - 1f, x + w + 1f, y + h * 0.5f - 0.6f * d);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, y, 0, y + h * 0.5f,
            new int[] { 0xFFFCFCFC, 0xFFF2F2F2, 0xFFE2E2E2 },
            new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        // Lower flap background (#FFFFFFFF at hinge -> #FFDADADA bottom)
        canvas.save();
        canvas.clipRect(x - 1f, y + h * 0.5f + 0.6f * d, x + w + 1f, y + h + 1f);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, y + h * 0.5f, 0, y + h,
            new int[] { 0xFFFFFFFF, 0xFFF2F2F2, 0xFFD8DCE2 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        // Outer metallic border
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1.1f * d));
        mPaint.setColor(0xFF999EA6);
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Split-flap digits with metallic charcoal sheen
        float fontSz = h * 0.72f;
        mTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mTextPaint.setTextSize(fontSz);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float cx = x + w * 0.5f;
        float baseline = y + h * 0.50f - (fm.ascent + fm.descent) * 0.5f;

        if (prog >= 0.99f) {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, false, d);
        } else if (prog < 0.5f) {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, prevText, cx, baseline, x, y, w, h, false, d);

            float scaleY = Math.max(0.05f, 1f - prog * 2f);
            canvas.save();
            canvas.clipRect(x, y, x + w, y + h * 0.5f);
            canvas.translate(0, y + h * 0.5f);
            canvas.scale(1f, scaleY);
            canvas.translate(0, -(y + h * 0.5f));
            mRect.set(x, y, x + w, y + h);
            mPaint.setColor(0xFFF0F0F0);
            canvas.drawRoundRect(mRect, r, r, mPaint);
            mTextPaint.setColor(0xFF14181E);
            canvas.drawText(prevText, cx, baseline, mTextPaint);
            canvas.restore();
        } else {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, prevText, cx, baseline, x, y, w, h, false, d);

            float scaleY = Math.max(0.05f, (prog - 0.5f) * 2f);
            canvas.save();
            canvas.clipRect(x, y + h * 0.5f, x + w, y + h);
            canvas.translate(0, y + h * 0.5f);
            canvas.scale(1f, scaleY);
            canvas.translate(0, -(y + h * 0.5f));
            mRect.set(x, y, x + w, y + h);
            mPaint.setColor(0xFFE8ECEF);
            canvas.drawRoundRect(mRect, r, r, mPaint);
            mTextPaint.setColor(0xFF14181E);
            canvas.drawText(curText, cx, baseline, mTextPaint);
            canvas.restore();
        }

        if (tag.length() > 0) {
            mTextPaint.setShader(null);
            mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            mTextPaint.setTextSize(10f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            mTextPaint.setColor(0xFF282C32);
            canvas.drawText(tag, x + 7f * d, y + h - 8f * d, mTextPaint);
        }

        // Authentic 1px flip_clock_divider + hinge shadow & metallic side hinge tabs
        mPaint.setShader(null);
        mPaint.setColor(0xFF42464E);
        canvas.drawRect(x + 1f * d, y + h * 0.5f - 0.9f * d, x + w - 1f * d, y + h * 0.5f + 0.5f * d, mPaint);
        mPaint.setColor(0xDDFFFFFF);
        canvas.drawRect(x + 1f * d, y + h * 0.5f + 0.5f * d, x + w - 1f * d, y + h * 0.5f + 1.4f * d, mPaint);

        float hingeW = 3.2f * d, hingeH = 7.5f * d, hy = y + h * 0.5f - hingeH * 0.5f;
        mPaint.setColor(0xFF3E444E);
        canvas.drawRect(x - 0.5f * d, hy, x + hingeW, hy + hingeH, mPaint);
        canvas.drawRect(x + w - hingeW, hy, x + w + 0.5f * d, hy + hingeH, mPaint);
        mPaint.setColor(0xFFC2C8D0);
        canvas.drawRect(x, hy + 1f * d, x + hingeW - 0.5f * d, hy + hingeH - 1f * d, mPaint);
        canvas.drawRect(x + w - hingeW + 0.5f * d, hy + 1f * d, x + w, hy + hingeH - 1f * d, mPaint);
    }

    private void drawClippedCardDigit(Canvas canvas, String text, float cx, float baseline,
                                      float x, float y, float w, float h, boolean top, float d) {
        canvas.save();
        if (top) {
            canvas.clipRect(x, y, x + w, y + h * 0.5f - 0.6f * d);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0, y, 0, y + h * 0.5f,
                0xFF2E3238, 0xFF0A0C10, Shader.TileMode.CLAMP));
        } else {
            canvas.clipRect(x, y + h * 0.5f + 0.6f * d, x + w, y + h);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0, y + h * 0.5f, 0, y + h,
                0xFF3A3E46, 0xFF0A0C10, Shader.TileMode.CLAMP));
        }
        canvas.drawText(text, cx, baseline, mTextPaint);
        mTextPaint.setShader(null);
        canvas.restore();
    }

    private Bitmap ensureWeatherBitmap(int size) {
        if (mWeatherBmp != null && !mWeatherBmp.isRecycled()
                && mWeatherBmpCond == mCondKind && mWeatherBmpSize == size) {
            return mWeatherBmp;
        }
        int s = Math.max(64, size);
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (mCondKind == COND_SUNNY) {
            draw3DSun(c, p, s * 0.50f, s * 0.46f, s * 0.27f);
        } else if (mCondKind == COND_CLEAR_NIGHT) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(s * 0.50f, s * 0.45f, s * 0.36f,
                0x66FFE890, 0x00FFE890, Shader.TileMode.CLAMP));
            c.drawCircle(s * 0.50f, s * 0.45f, s * 0.36f, p);
            p.setShader(null);
            p.setColor(0xFFF6E284);
            c.drawCircle(s * 0.50f, s * 0.44f, s * 0.21f, p);
            p.setColor(0xFF1C2434);
            c.drawCircle(s * 0.58f, s * 0.38f, s * 0.17f, p);
        } else {
            if (mCondKind == COND_CLOUDY) {
                draw3DSun(c, p, s * 0.38f, s * 0.35f, s * 0.20f);
            }
            drawVolumetricCloud(c, p, s, mCondKind == COND_RAIN);
            if (mCondKind == COND_RAIN) {
                p.setColor(0xFFFFFFFF);
                p.setShader(new LinearGradient(0, s * 0.66f, 0, s * 0.90f,
                    0xFF60D8FF, 0xFF1E78D8, Shader.TileMode.CLAMP));
                float[] rx = { s * 0.34f, s * 0.50f, s * 0.66f };
                float[] ry = { s * 0.72f, s * 0.78f, s * 0.71f };
                for (int i = 0; i < 3; i++) {
                    Path drop = new Path();
                    drop.moveTo(rx[i], ry[i]);
                    drop.quadTo(rx[i] - s * 0.045f, ry[i] + s * 0.08f, rx[i], ry[i] + s * 0.12f);
                    drop.quadTo(rx[i] + s * 0.045f, ry[i] + s * 0.08f, rx[i], ry[i]);
                    drop.close();
                    c.drawPath(drop, p);
                }
                p.setShader(null);
            }
        }

        mWeatherBmp = bmp;
        mWeatherBmpCond = mCondKind;
        mWeatherBmpSize = s;
        return bmp;
    }

    private static void draw3DSun(Canvas c, Paint p, float cx, float cy, float r) {
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(cx, cy, r * 2.0f,
            0x90FFC830, 0x00FFC830, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 2.0f, p);
        p.setShader(new RadialGradient(cx - r * 0.28f, cy - r * 0.28f, r * 1.3f,
            new int[] { 0xFFFFFAAC, 0xFFFFCA28, 0xFFE67E00 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    // Soft-edged volumetric cotton cloud (common_m_weather_03 look: zero hard stroke rings!)
    private static void drawVolumetricCloud(Canvas c, Paint p, int s, boolean storm) {
        Path base = new Path();
        base.addCircle(s * 0.33f, s * 0.58f, s * 0.14f, Path.Direction.CW);
        base.addCircle(s * 0.51f, s * 0.48f, s * 0.19f, Path.Direction.CW);
        base.addCircle(s * 0.68f, s * 0.54f, s * 0.15f, Path.Direction.CW);
        base.addCircle(s * 0.78f, s * 0.61f, s * 0.11f, Path.Direction.CW);
        base.addRoundRect(new RectF(s * 0.22f, s * 0.55f, s * 0.86f, s * 0.72f),
            s * 0.09f, s * 0.09f, Path.Direction.CW);

        // Soft cast drop shadow beneath
        c.save();
        c.translate(0f, s * 0.03f);
        p.setShader(null);
        p.setColor(0x44000000);
        c.drawPath(base, p);
        c.restore();

        // Main soft pearlescent body
        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(s * 0.3f, s * 0.30f, s * 0.65f, s * 0.73f,
            storm ? new int[] { 0xFFE4EAF0, 0xFFB8C4D2, 0xFF8492A2 }
                  : new int[] { 0xFFFFFFFF, 0xFFEBF0F6, 0xFFC2CCD8 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawPath(base, p);
        p.setShader(null);

        // Layered soft radial cotton highlights (no hard lines!)
        float[][] puffs = {
            { 0.50f, 0.43f, 0.18f },
            { 0.34f, 0.55f, 0.13f },
            { 0.67f, 0.51f, 0.14f },
            { 0.77f, 0.59f, 0.10f },
        };
        for (int i = 0; i < puffs.length; i++) {
            float px = s * puffs[i][0], py = s * puffs[i][1], pr = s * puffs[i][2];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(px - pr * 0.18f, py - pr * 0.22f, pr,
                storm ? 0xCCF4F8FC : 0xEEFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(px, py, pr, p);
        }
        p.setShader(null);
    }
}
