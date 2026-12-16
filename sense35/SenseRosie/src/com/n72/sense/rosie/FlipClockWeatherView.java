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

        // Single translucent smoked-glass clock_add_weather_base (tighter edges & darker weather tray)
        float baseLeft = Math.round(w * 0.036f);
        float baseRight = w - baseLeft;
        float baseTop = Math.max(28f * d, h * 0.19f);
        float baseBot = h - 4f * d;
        float r = 9f * d;

        p.setColor(0x42000000);
        c.drawRoundRect(new RectF(baseLeft, baseTop + 2f * d, baseRight, baseBot + 3f * d), r, r, p);

        p.setColor(0xFFFFFFFF);
        p.setShader(new LinearGradient(0, baseTop, 0, baseBot,
            new int[] { 0x646E7682, 0x8C2A303A, 0xC810141A, 0xDC080A0E },
            new float[] { 0f, 0.28f, 0.45f, 1f }, Shader.TileMode.CLAMP));
        RectF housing = new RectF(baseLeft, baseTop, baseRight, baseBot);
        c.drawRoundRect(housing, r, r, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1f * d));
        p.setColor(0x55DCE0E6);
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

        float baseLeft = Math.round(w * 0.036f);
        float baseRight = w - baseLeft;
        float baseBot = h - 4f * d;

        // Flip cards occupy top ~63% of widget height flush with smoked-glass housing
        float cardPadX = Math.round(w * 0.056f);
        float gap = Math.round(9f * d);
        float cardTop = 4f * d;
        float cardH = Math.min(116f * d, Math.max(82f * d, h * 0.625f));
        float cardW = (w - 2f * cardPadX - gap) * 0.5f;

        drawFlipCard(canvas, cardPadX, cardTop, cardW, cardH, mPrevHour, mCurHour, mFlipHourProg, mAmPm, d);
        drawFlipCard(canvas, cardPadX + cardW + gap, cardTop, cardW, cardH, mPrevMin, mCurMin, mFlipMinProg, "", d);

        // Weather text row sits cleanly inside lower dark region of smoked-glass housing
        float infoTop = cardTop + cardH + 5f * d;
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

        // Right block matching EVO 4G photo: Date at top-right, huge 15° left of stacked H:/L:
        mTextPaint.setTextAlign(Paint.Align.RIGHT);
        mTextPaint.setColor(0xFFD6DCE4);
        mTextPaint.setTextSize(10f * d);
        canvas.drawText(mDateStr, textRight, infoTop + 11f * d, mTextPaint);

        mTextPaint.setColor(0xFFD0D6DE);
        mTextPaint.setTextSize(9.5f * d);
        canvas.drawText(mHigh, textRight, infoTop + 25f * d, mTextPaint);
        canvas.drawText(mLow,  textRight, infoTop + 37f * d, mTextPaint);

        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(23.5f * d);
        canvas.drawText(mTemp, textRight - 34f * d, infoTop + 37f * d, mTextPaint);
        mTextPaint.setShadowLayer(0f, 0f, 0f, 0);

        // Organic fluffy cumulus weather cloud overlapping center-bottom card edge
        int iconSize = Math.round(108f * d);
        Bitmap wb = ensureWeatherBitmap(iconSize);
        float wx = w * 0.50f - iconSize * 0.48f;
        float wy = cardTop + cardH - iconSize * 0.40f;
        mPaint.setShader(null);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawBitmap(wb, wx, wy, mPaint);
    }

    private void drawFlipCard(Canvas canvas, float x, float y, float w, float h,
                              String prevText, String curText, float prog, String tag, float d) {
        float r = 8f * d;

        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setShader(null);
        mPaint.setColor(0x4C000000);
        canvas.drawRoundRect(new RectF(x + 1f * d, y + 3f * d, x + w + 1f * d, y + h + 4f * d), r, r, mPaint);

        // Stacked paper page rims (clean, subtle, no side metal brackets)
        mPaint.setColor(0xFFAAB0B8);
        canvas.drawRoundRect(new RectF(x, y + 2f * d, x + w, y + h + 2f * d), r, r, mPaint);
        mPaint.setColor(0xFFCDD2D8);
        canvas.drawRoundRect(new RectF(x, y - 1.2f * d, x + w, y + h + 0.8f * d), r, r, mPaint);

        // Upper flap (cool silver-white)
        mRect.set(x, y, x + w, y + h);
        canvas.save();
        canvas.clipRect(x - 1f, y - 1f, x + w + 1f, y + h * 0.5f - 0.5f * d);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, y, 0, y + h * 0.5f,
            new int[] { 0xFFF0F3F8, 0xFFE2E6EC, 0xFFC8CED6 },
            new float[] { 0f, 0.52f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        // Lower flap (warm-ivory bright contrast)
        canvas.save();
        canvas.clipRect(x - 1f, y + h * 0.5f + 0.5f * d, x + w + 1f, y + h + 1f);
        mPaint.setColor(0xFFFFFFFF);
        mPaint.setShader(new LinearGradient(0, y + h * 0.5f, 0, y + h,
            new int[] { 0xFFFEFEFE, 0xFFF2F2F4, 0xFFD4D7DC },
            new float[] { 0f, 0.58f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);
        canvas.restore();

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(Math.max(1f, 1f * d));
        mPaint.setColor(0xFF90969E);
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Stock flip_0..9 (measured): glyph height ~72% of the visible card, stem ~0.13 of
        // glyph height -> Droid Sans regular weight (stem ~0.13 cap) at cap = 0.68h, condensed.
        float fontSz = h * 0.95f;
        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        mTextPaint.setStrokeWidth(0.4f * d);
        mTextPaint.setTextScaleX(0.86f);
        mTextPaint.setTextSize(fontSz);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        float cx = x + w * 0.5f;
        // centre on digit cap height (Droid Sans cap ~0.714 em), not the font box
        float baseline = y + h * 0.50f + 0.357f * fontSz;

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
            mTextPaint.setShader(null);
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
            mTextPaint.setShader(null);
            mTextPaint.setColor(0xFF14181E);
            canvas.drawText(curText, cx, baseline, mTextPaint);
            canvas.restore();
        }
        mTextPaint.setStyle(Paint.Style.FILL);
        mTextPaint.setTextScaleX(1f);

        if (tag.length() > 0) {
            mTextPaint.setShader(null);
            mTextPaint.setTypeface(Typeface.SANS_SERIF);
            mTextPaint.setTextSize(9.5f * d);
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            mTextPaint.setColor(0xFF2C3036);
            canvas.drawText(tag, x + 6f * d, y + h - 8f * d, mTextPaint);
        }

        // Razor-thin horizontal split line (clean card seam, no chunky side blocks)
        mPaint.setShader(null);
        mPaint.setColor(0x99383E46);
        canvas.drawRect(x + 1f, y + h * 0.5f - 0.45f * d, x + w - 1f, y + h * 0.5f + 0.25f * d, mPaint);
        mPaint.setColor(0xD8FFFFFF);
        canvas.drawRect(x + 1f, y + h * 0.5f + 0.25f * d, x + w - 1f, y + h * 0.5f + 0.85f * d, mPaint);
    }

    private void drawClippedCardDigit(Canvas canvas, String text, float cx, float baseline,
                                      float x, float y, float w, float h, boolean top, float d) {
        canvas.save();
        if (top) {
            canvas.clipRect(x, y, x + w, y + h * 0.5f - 0.5f * d);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0, y + h * 0.1f, 0, y + h * 0.5f,
                0xFF686C72, 0xFF06080A, Shader.TileMode.CLAMP));
        } else {
            canvas.clipRect(x, y + h * 0.5f + 0.5f * d, x + w, y + h);
            mTextPaint.setColor(0xFFFFFFFF);
            mTextPaint.setShader(new LinearGradient(0, y + h * 0.5f, 0, y + h * 0.9f,
                0xFF5C6066, 0xFF040608, Shader.TileMode.CLAMP));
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
        if (mWeatherBmp != null) mWeatherBmp.recycle();
        int s = Math.max(64, size);
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (mCondKind == COND_SUNNY) {
            draw3DSun(c, p, s * 0.50f, s * 0.48f, s * 0.25f);
        } else if (mCondKind == COND_CLEAR_NIGHT) {
            p.setColor(0xFFFFFFFF);
            p.setShader(new RadialGradient(s * 0.50f, s * 0.45f, s * 0.36f,
                0x66FFE890, 0x00FFE890, Shader.TileMode.CLAMP));
            c.drawCircle(s * 0.50f, s * 0.45f, s * 0.36f, p);
            p.setShader(null);
            p.setColor(0xFFF6E284);
            c.drawCircle(s * 0.50f, s * 0.44f, s * 0.20f, p);
            p.setColor(0xFF1C2434);
            c.drawCircle(s * 0.58f, s * 0.38f, s * 0.16f, p);
        } else {
            // Pure asymmetrical billowy cumulus cloud on Cloudy (matches EVO 4G photo)
            drawCumulusCloud(c, p, s, mCondKind == COND_RAIN);
            if (mCondKind == COND_RAIN) {
                p.setColor(0xFFFFFFFF);
                p.setShader(new LinearGradient(0, s * 0.66f, 0, s * 0.88f,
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
        }

        mWeatherBmp = bmp;
        mWeatherBmpCond = mCondKind;
        mWeatherBmpSize = s;
        return bmp;
    }

    private static void draw3DSun(Canvas c, Paint p, float cx, float cy, float r) {
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(cx, cy, r * 1.9f,
            0x80FFC830, 0x00FFC830, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 1.9f, p);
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
