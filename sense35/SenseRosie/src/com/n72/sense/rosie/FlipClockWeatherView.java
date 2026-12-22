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
 * HTC Sense 3.5 4x2 Flip Clock & Weather Widget tailored to media_1796242624235_b118a5d8.jpg + Pico RE:
 * - Single translucent smoked-glass card (clock_add_weather_base) behind cards & weather info
 * - Stacked white/silver split-flap cards with thin/regular condensed two-band metallic digits
 * - Huge "15°" beside stacked H/L + date on right, City/Condition on left
 * - Multi-puff organic volumetric cumulus cloud overlapping the bottom-center seam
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
    private final Calendar mCal = Calendar.getInstance();
    private final SimpleDateFormat mDateFmt = new SimpleDateFormat("EEE, MMM d", Locale.US);
    private int mLastDayOfYear = -1;
    private int mLastYear = -1;

    private String mPrevHour = "", mPrevMin = "";
    private String mCurHour = "12", mCurMin = "00", mAmPm = "PM";
    private String mDateStr = "Thu, Dec 3";
    private String mCity = "Cupertino";
    private String mCondition = "Cloudy";
    private String mTemp = "15\u00B0";
    private String mHigh = "H: 18\u00B0";
    private String mLow  = "L: 11\u00B0";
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

    private Bitmap mClockFaceBmp;
    private Canvas mClockFaceCanvas;
    private int mClockFaceW = 0, mClockFaceH = 0;
    private long mClockFaceHash = 0L;
    private boolean mClockFaceValid = false;

    private static int hc(String s) {
        return s == null ? 0 : s.hashCode();
    }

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
        mHandler.removeCallbacks(mTick);
        if (getVisibility() == View.VISIBLE) {
            updateClockState(false);
            mHandler.postDelayed(mTick, 1000L);
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        mHandler.removeCallbacks(mTick);
        if (visibility == View.VISIBLE) {
            updateClockState(false);
            mHandler.postDelayed(mTick, 1000L);
        } else {
            mHandler.removeCallbacks(mAnimStep);
        }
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
        if (mCondKind == COND_SUNNY) { mCondition = "Sunny"; mTemp = "22\u00B0"; mHigh = "H: 24\u00B0"; mLow = "L: 13\u00B0"; }
        else if (mCondKind == COND_RAIN) { mCondition = "Showers"; mTemp = "13\u00B0"; mHigh = "H: 15\u00B0"; mLow = "L:  9\u00B0"; }
        else if (mCondKind == COND_CLEAR_NIGHT) { mCondition = "Clear Night"; mTemp = "11\u00B0"; mHigh = "H: 17\u00B0"; mLow = "L:  9\u00B0"; }
        else { mCondition = "Cloudy"; mTemp = "15\u00B0"; mHigh = "H: 18\u00B0"; mLow = "L: 11\u00B0"; }
        if (mWeatherBmp != null) { mWeatherBmp.recycle(); mWeatherBmp = null; }
        invalidate();
    }

    private void updateClockState(boolean immediate) {
        mCal.setTimeInMillis(System.currentTimeMillis());
        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hour = is24 ? mCal.get(Calendar.HOUR_OF_DAY) : mCal.get(Calendar.HOUR);
        if (!is24 && hour == 0) hour = 12;
        int min = mCal.get(Calendar.MINUTE);
        String newH = String.valueOf(hour);
        String newM = (min < 10 ? "0" : "") + min;
        String newAmPm = is24 ? "" : (mCal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        int dayOfYear = mCal.get(Calendar.DAY_OF_YEAR);
        int year = mCal.get(Calendar.YEAR);
        String newDate = mDateStr;
        if (immediate || dayOfYear != mLastDayOfYear || year != mLastYear) {
            mLastDayOfYear = dayOfYear;
            mLastYear = year;
            newDate = mDateFmt.format(mCal.getTime());
        }

        boolean changed = !newH.equals(mCurHour) || !newM.equals(mCurMin)
            || !newAmPm.equals(mAmPm) || !newDate.equals(mDateStr);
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
        } else if (changed) {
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
                            String hi = "H: 18\u00B0", lo = "L: 11\u00B0";
                            if (wArr != null && wArr.length() > 0) {
                                JSONObject w0 = wArr.getJSONObject(0);
                                hi = "H: " + w0.optString("maxtempC", "18") + "\u00B0";
                                lo = "L: " + w0.optString("mintempC", "11") + "\u00B0";
                            }
                            final String fDesc = desc;
                            final String fCity = cityName;
                            final String fHi = hi, fLo = lo;
                            String low = desc.toLowerCase(Locale.US);
                            final int kind = (low.contains("rain") || low.contains("shower") || low.contains("drizzle"))
                                ? COND_RAIN
                                : (low.contains("sun") || low.contains("clear")) ? COND_SUNNY : COND_CLOUDY;
                            mHandler.post(new Runnable() {
                                @Override public void run() {
                                    mTemp = tc;
                                    mCondition = fDesc;
                                    mCity = fCity;
                                    mHigh = fHi;
                                    mLow = fLo;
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

        // Neutral smoked-glass housing (300x170 in 320-wide coords, alpha=179 / 0xB3, no blue cast)
        float sx = w / 320f;
        float baseLeft = Math.round(10f * sx);
        float baseRight = Math.round(309f * sx);
        float baseTop = Math.max(28f * d, h * 0.214f);
        float baseBot = h - 3f * d;
        float r = 10f * d;
        float shelfY = baseTop + (baseBot - baseTop) * 0.42f;

        // 4px drop shadow beneath glass housing
        p.setColor(0x52000000);
        c.drawRoundRect(new RectF(baseLeft, baseTop + 3f * d, baseRight, baseBot + 4f * d), r, r, p);

        // Clip rounded neutral smoked-glass housing
        RectF housing = new RectF(baseLeft, baseTop, baseRight, baseBot);
        Path hp = new Path();
        hp.addRoundRect(housing, r, r, Path.Direction.CW);
        c.save();
        c.clipPath(hp);

        p.setColor(0xFFFFFFFF);
        // Upper shelf (#B3858585 -> #B3393939)
        p.setShader(new LinearGradient(0f, baseTop, 0f, shelfY,
            0xB3858585, 0xB3393939, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, baseTop, baseRight, shelfY, p);

        // Lower body (#B3232323 -> #B31A1A1A)
        p.setShader(new LinearGradient(0f, shelfY, 0f, baseBot,
            0xB3232323, 0xB31A1A1A, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, shelfY, baseRight, baseBot, p);

        // Bottom-center glass glow (#B34D4D4D fading out)
        p.setShader(new RadialGradient(w * 0.50f, baseBot - 8f * d, (baseRight - baseLeft) * 0.46f,
            0xB34D4D4D, 0x004D4D4D, Shader.TileMode.CLAMP));
        c.drawRect(baseLeft, shelfY - 12f * d, baseRight, baseBot, p);

        // Top bevel specular line (#B3D4D4D4)
        p.setShader(null);
        p.setColor(0xB3D4D4D4);
        c.drawRect(baseLeft, baseTop, baseRight, baseTop + Math.max(1f, 1.2f * d), p);
        c.restore();

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(0x70000000);
        c.drawRoundRect(new RectF(baseLeft + 0.5f, baseTop + 0.5f, baseRight - 0.5f, baseBot - 0.5f), r, r, p);

        mHousingBmp = bmp;
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        boolean resting = (mFlipHourProg >= 0.99f && mFlipMinProg >= 0.99f);
        // Allocation-free face key (String.hashCode is cached per instance)
        long key = 17L;
        key = key * 31 + hc(mCurHour);
        key = key * 31 + hc(mCurMin);
        key = key * 31 + hc(mAmPm);
        key = key * 31 + hc(mDateStr);
        key = key * 31 + mCondKind;
        key = key * 31 + hc(mCity);
        key = key * 31 + hc(mCondition);
        key = key * 31 + hc(mTemp);
        key = key * 31 + hc(mHigh);
        key = key * 31 + hc(mLow);

        if (mClockFaceBmp == null || mClockFaceBmp.isRecycled() || mClockFaceW != w || mClockFaceH != h) {
            if (mClockFaceBmp != null) mClockFaceBmp.recycle();
            mClockFaceBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mClockFaceCanvas = new Canvas(mClockFaceBmp);
            mClockFaceW = w;
            mClockFaceH = h;
            mClockFaceValid = false;
        }

        if (!resting || !mClockFaceValid || mClockFaceHash != key) {
            mClockFaceBmp.eraseColor(0);
            renderClockFace(mClockFaceCanvas, w, h, d);
            mClockFaceHash = key;
            mClockFaceValid = resting;
        }

        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(mClockFaceBmp, 0f, 0f, mPaint);
    }

    private void renderClockFace(Canvas canvas, int w, int h, float d) {
        Bitmap hb = ensureHousingBitmap(w, h, d);
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(hb, 0f, 0f, mPaint);

        float sx = w / 320f;
        float baseLeft = Math.round(10f * sx);
        float baseRight = Math.round(309f * sx);
        float baseTop = Math.max(28f * d, h * 0.214f);

        // Portrait 3-leaf stacked flip cards: keep 50dp headroom below cards for weather strip
        float baseBot = h - 3f * d;
        float cardLeftX = 37f * sx;
        float cardRightX = 172f * sx;
        float cardW = 110f * sx;
        float cardTop = Math.max(4f * d, baseTop - 15f * d);
        float maxCardH = Math.max(76f * d, baseBot - cardTop - 48f * d);
        float cardH = Math.min(116f * d, maxCardH);

        drawFlipCard(canvas, cardLeftX, cardTop, cardW, cardH, mPrevHour, mCurHour, mFlipHourProg, mAmPm, d);
        drawFlipCard(canvas, cardRightX, cardTop, cardW, cardH, mPrevMin, mCurMin, mFlipMinProg, "", d);

        // Weather text row inside lower dark glass housing
        float infoTop = cardTop + cardH + 6f * d;
        float textLeft = baseLeft + 11f * d;
        float textRight = baseRight - 11f * d;

        mTextPaint.setShader(null);
        mTextPaint.setStyle(Paint.Style.FILL);
        mTextPaint.setShadowLayer(1.5f * d, 0f, 1f * d, 0xDD000000);
        mTextPaint.setTypeface(Typeface.SANS_SERIF);
        mTextPaint.setTextScaleX(1f);

        mTextPaint.setTextAlign(Paint.Align.LEFT);
        mTextPaint.setColor(0xFFF6F8FA);
        mTextPaint.setTextSize(13f * d);
        canvas.drawText(mCity, textLeft, infoTop + 13f * d, mTextPaint);

        mTextPaint.setColor(0xFFD0D6DE);
        mTextPaint.setTextSize(10.5f * d);
        canvas.drawText(mCondition, textLeft, infoTop + 28f * d, mTextPaint);

        // Right block: Date on top, 27sp Temp dynamically cleared to left of stacked H/L
        mTextPaint.setTextAlign(Paint.Align.RIGHT);
        mTextPaint.setColor(0xFFD6DCE4);
        mTextPaint.setTextSize(10f * d);
        canvas.drawText(mDateStr, textRight, infoTop + 10f * d, mTextPaint);

        mTextPaint.setColor(0xFFD0D6DE);
        mTextPaint.setTextSize(9.5f * d);
        float hlW = Math.max(mTextPaint.measureText(mHigh), mTextPaint.measureText(mLow));
        canvas.drawText(mHigh, textRight, infoTop + 24f * d, mTextPaint);
        canvas.drawText(mLow,  textRight, infoTop + 36f * d, mTextPaint);

        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(27f * d);
        canvas.drawText(mTemp, textRight - hlW - 5f * d, infoTop + 37f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);

        // Volumetric 3D sun+cloud (~104x72) centered at x=160 overlapping bottom inner corners of BOTH cards
        int iconW = Math.round(104f * sx);
        int iconH = Math.round(72f * d);
        Bitmap wb = ensureWeatherBitmap(iconW, iconH);
        float wx = 160f * sx - iconW * 0.5f;
        float wy = cardTop + cardH - iconH * 0.52f;
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(wb, wx, wy, mPaint);
    }

    private void drawFlipCard(Canvas canvas, float x, float y, float w, float h,
                              String prevText, String curText, float prog, String tag, float d) {
        float r = 7f * d;

        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(null);
        // Cast drop shadow below stacked 3-leaf card
        mPaint.setColor(0x5A000000);
        canvas.drawRoundRect(new RectF(x + 1f * d, y + 6f * d, x + w + 1f * d, y + h + 7f * d), r, r, mPaint);

        // 3 staggered stacked leaf edges top and bottom
        mPaint.setColor(0xFF9EA2A8);
        canvas.drawRoundRect(new RectF(x, y + 3.6f * d, x + w, y + h + 4.2f * d), r, r, mPaint);
        mPaint.setColor(0xFFBFC3C8);
        canvas.drawRoundRect(new RectF(x, y + 1.8f * d, x + w, y + h + 2.2f * d), r, r, mPaint);
        mPaint.setColor(0xFFDCDFE3);
        canvas.drawRoundRect(new RectF(x, y - 2.6f * d, x + w, y + h + 0.6f * d), r, r, mPaint);
        mPaint.setColor(0xFFCACDD2);
        canvas.drawRoundRect(new RectF(x, y - 1.3f * d, x + w, y + h), r, r, mPaint);

        // Upper leaf (#F4F5F7 -> #D4D7DC)
        mRect.set(x, y, x + w, y + h);
        canvas.save();
        canvas.clipRect(x - 1f, y - 1f, x + w + 1f, y + h * 0.5f - 0.5f * d);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0f, y, 0f, y + h * 0.5f,
            0xFFF4F5F7, 0xFFD4D7DC, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        // Lower leaf (#ECEDF0 -> #E4E6EA -> #CFD2D8)
        canvas.save();
        canvas.clipRect(x - 1f, y + h * 0.5f + 0.5f * d, x + w + 1f, y + h + 1f);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0f, y + h * 0.5f, 0f, y + h,
            new int[] { 0xFFECEDF0, 0xFFE4E6EA, 0xFFCFD2D8 },
            new float[] { 0f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(0xFF909090);
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Bold condensed two-zone split-metal digits (~65% card height with breathing room)
        float fontSz = h * 0.86f;
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setStyle(Paint.Style.FILL);
        mTextPaint.setTextScaleX(curText.length() >= 2 ? 0.72f : 0.78f);
        mTextPaint.setTextSize(fontSz);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        float cx = x + w * 0.5f;
        float baseline = y + h * 0.50f + 0.34f * fontSz;

        if (prog >= 0.99f) {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, false, d);
        } else if (prog < 0.5f) {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, prevText, cx, baseline, x, y, w, h, false, d);

            float scaleY = Math.max(0.05f, 1f - prog * 2f);
            canvas.save();
            canvas.clipRect(x, y, x + w, y + h * 0.5f);
            canvas.translate(0f, y + h * 0.5f);
            canvas.scale(1f, scaleY);
            canvas.translate(0f, -(y + h * 0.5f));
            mRect.set(x, y, x + w, y + h);
            mPaint.setColor(0xFFF4F4F4);
            canvas.drawRoundRect(mRect, r, r, mPaint);
            mTextPaint.setShader(null);
            mTextPaint.setColor(0xFF141414);
            canvas.drawText(prevText, cx, baseline, mTextPaint);
            canvas.restore();
        } else {
            drawClippedCardDigit(canvas, curText, cx, baseline, x, y, w, h, true, d);
            drawClippedCardDigit(canvas, prevText, cx, baseline, x, y, w, h, false, d);

            float scaleY = Math.max(0.05f, (prog - 0.5f) * 2f);
            canvas.save();
            canvas.clipRect(x, y + h * 0.5f, x + w, y + h);
            canvas.translate(0f, y + h * 0.5f);
            canvas.scale(1f, scaleY);
            canvas.translate(0f, -(y + h * 0.5f));
            mRect.set(x, y, x + w, y + h);
            mPaint.setColor(0xFFEEEEEE);
            canvas.drawRoundRect(mRect, r, r, mPaint);
            mTextPaint.setShader(null);
            mTextPaint.setColor(0xFF141414);
            canvas.drawText(curText, cx, baseline, mTextPaint);
            canvas.restore();
        }
        mTextPaint.setTextScaleX(1f);

        if (tag.length() > 0) {
            mTextPaint.setShader(null);
            mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            mTextPaint.setTextSize(9.5f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            mTextPaint.setColor(0xFF141414);
            canvas.drawText(tag, x + 6f * d, y + h - 7f * d, mTextPaint);
        }

        // Crisp 1.2dp #767A80 fold crease + subtle lower specular
        mPaint.setShader(null);
        mPaint.setColor(0xFF767A80);
        canvas.drawRect(x + 1f, y + h * 0.5f - 0.6f * d, x + w - 1f, y + h * 0.5f + 0.6f * d, mPaint);
        mPaint.setColor(0x60FFFFFF);
        canvas.drawRect(x + 1f, y + h * 0.5f + 0.6f * d, x + w - 1f, y + h * 0.5f + 1.2f * d, mPaint);
    }

    private void drawClippedCardDigit(Canvas canvas, String text, float cx, float baseline,
                                      float x, float y, float w, float h, boolean top, float d) {
        canvas.save();
        if (top) {
            canvas.clipRect(x, y, x + w, y + h * 0.5f - 0.5f * d);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0f, y + h * 0.08f, 0f, y + h * 0.5f,
                new int[] { 0xFF646464, 0xFF222222, 0xFF000000 },
                new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        } else {
            canvas.clipRect(x, y + h * 0.5f + 0.5f * d, x + w, y + h);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0f, y + h * 0.5f, 0f, y + h * 0.92f,
                new int[] { 0xFF383838, 0xFF1C1C1C, 0xFF000000 },
                new float[] { 0f, 0.42f, 1f }, Shader.TileMode.CLAMP));
        }
        canvas.drawText(text, cx, baseline, mTextPaint);
        mTextPaint.setShader(null);
        canvas.restore();
    }

    private Bitmap ensureWeatherBitmap(int iconW, int iconH) {
        int keySize = (iconW << 16) | (iconH & 0xFFFF);
        if (mWeatherBmp != null && !mWeatherBmp.isRecycled()
                && mWeatherBmpCond == mCondKind && mWeatherBmpSize == keySize) {
            return mWeatherBmp;
        }
        if (mWeatherBmp != null) mWeatherBmp.recycle();
        int bw = Math.max(72, iconW);
        int bh = Math.max(52, iconH);
        int s = Math.min(bw, Math.round(bh * 1.18f));
        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (mCondKind == COND_SUNNY) {
            draw3DSun(c, p, bw * 0.50f, bh * 0.48f, bh * 0.30f);
        } else if (mCondKind == COND_CLEAR_NIGHT) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(bw * 0.50f, bh * 0.46f, bh * 0.44f,
                0x66FFE890, 0x00FFE890, Shader.TileMode.CLAMP));
            c.drawCircle(bw * 0.50f, bh * 0.46f, bh * 0.44f, p);
            p.setShader(null);
            p.setColor(0xFFF6E284);
            c.drawCircle(bw * 0.50f, bh * 0.45f, bh * 0.25f, p);
            p.setColor(0xFF1C2434);
            c.drawCircle(bw * 0.57f, bh * 0.37f, bh * 0.20f, p);
        } else {
            // Volumetric 3D sun peeking behind fluffy cumulus cloud (classic Sense 3.5)
            if (mCondKind == COND_CLOUDY) {
                draw3DSun(c, p, bw * 0.63f, bh * 0.38f, bh * 0.22f);
            }
            c.save();
            c.translate((bw - s) * 0.5f, (bh - s) * 0.38f + bh * 0.08f);
            drawCumulusCloud(c, p, s, mCondKind == COND_RAIN);
            if (mCondKind == COND_RAIN) {
                p.setColor(0xFFFFFFFF);
                p.setShader(new LinearGradient(0f, s * 0.66f, 0f, s * 0.88f,
                    0xFF60D8FF, 0xFF1E78D8, Shader.TileMode.CLAMP));
                float[] rx = { s * 0.34f, s * 0.50f, s * 0.66f };
                float[] ry = { s * 0.72f, s * 0.77f, s * 0.71f };
                for (int i = 0; i < 3; i++) {
                    Path drop = new Path();
                    drop.moveTo(rx[i], ry[i]);
                    drop.quadTo(rx[i] - s * 0.04f, ry[i] + s * 0.08f, rx[i], ry[i] + s * 0.12f);
                    drop.quadTo(rx[i] + s * 0.04f, ry[i] + s * 0.08f, rx[i], ry[i]);
                    drop.close();
                    c.drawPath(drop, p);
                }
                p.setShader(null);
            }
            c.restore();
        }

        mWeatherBmp = bmp;
        mWeatherBmpCond = mCondKind;
        mWeatherBmpSize = keySize;
        return bmp;
    }

    private static void draw3DSun(Canvas c, Paint p, float cx, float cy, float r) {
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(cx, cy, r * 1.40f,
            0x78FFC830, 0x00FFC830, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 1.40f, p);
        p.setShader(new RadialGradient(cx - r * 0.25f, cy - r * 0.25f, r * 1.25f,
            new int[] { 0xFFFFFAAC, 0xFFFFCA28, 0xFFE67E00 },
            new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    // Irregular layered cotton-puff cumulus cloud (evo 4G style, feathered soft edges)
    private static void drawCumulusCloud(Canvas c, Paint p, int s, boolean storm) {
        // Subtle ambient drop shadow under cloud base
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(s * 0.52f, s * 0.66f, s * 0.34f,
            0x55000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(s * 0.52f, s * 0.66f, s * 0.34f, p);

        // Darker underside cumulus puffs first (wider asymmetrical silhouette matching EVO 4G photo)
        float[][] shadowPuffs = {
            { 0.24f, 0.62f, 0.14f }, { 0.38f, 0.65f, 0.17f }, { 0.54f, 0.66f, 0.18f },
            { 0.71f, 0.63f, 0.16f }, { 0.82f, 0.59f, 0.11f }, { 0.52f, 0.58f, 0.19f },
            { 0.67f, 0.54f, 0.17f },
        };
        int shadeTop = storm ? 0xFFB0BCC8 : 0xFFDCE4EE;
        int shadeEdge = storm ? 0x00748090 : 0x00929DAE;
        int shadeBot = storm ? 0xDD7E8A98 : 0xE6A2AEBE;
        for (int i = 0; i < shadowPuffs.length; i++) {
            float px = s * shadowPuffs[i][0], py = s * shadowPuffs[i][1], pr = s * shadowPuffs[i][2];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(px, py - pr * 0.12f, pr,
                new int[] { shadeTop, shadeBot, shadeEdge },
                new float[] { 0f, 0.72f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(px, py, pr, p);
        }

        // Crisp mid-body cotton tufts (asymmetrical crest slightly right of center)
        float[][] midPuffs = {
            { 0.21f, 0.57f, 0.11f }, { 0.33f, 0.49f, 0.14f }, { 0.46f, 0.44f, 0.17f },
            { 0.58f, 0.38f, 0.18f }, { 0.71f, 0.48f, 0.15f }, { 0.81f, 0.55f, 0.11f },
            { 0.37f, 0.57f, 0.14f }, { 0.53f, 0.55f, 0.16f }, { 0.68f, 0.57f, 0.13f },
        };
        int midCore = storm ? 0xFFE4ECF4 : 0xFFF6F9FC;
        int midEdge = storm ? 0x00BCC6D2 : 0x00DCE2EA;
        for (int i = 0; i < midPuffs.length; i++) {
            float px = s * midPuffs[i][0], py = s * midPuffs[i][1], pr = s * midPuffs[i][2];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(px, py, pr,
                new int[] { midCore, midCore, midEdge },
                new float[] { 0f, 0.68f, 1f }, Shader.TileMode.CLAMP));
            c.drawCircle(px, py, pr, p);
        }

        // Top sunlit bright white fluffy highlights
        float[][] topPuffs = {
            { 0.57f, 0.34f, 0.14f }, { 0.45f, 0.41f, 0.12f }, { 0.67f, 0.44f, 0.12f },
            { 0.35f, 0.46f, 0.10f }, { 0.51f, 0.50f, 0.12f },
        };
        for (int i = 0; i < topPuffs.length; i++) {
            float px = s * topPuffs[i][0], py = s * topPuffs[i][1], pr = s * topPuffs[i][2];
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(px, py, pr,
                storm ? 0xC8F0F4F8 : 0xF0FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(px, py, pr, p);
        }
        p.setShader(null);
    }
}
