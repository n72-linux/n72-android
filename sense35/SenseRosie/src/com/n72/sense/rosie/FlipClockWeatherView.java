package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.view.View;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * HTC Sense 3.5 Split-Flap Flip Clock + Overlapping 3D Weather Widget.
 * Renders the iconic dual white/silver cards with center hinge, AM/PM badge,
 * 3D Camera split-flap animation on minute ticks, dark weather bar, and
 * overlapping weather graphics (cloud, sun, rain, moon).
 */
public final class FlipClockWeatherView extends View {
    public static final int COND_CLOUDY = 0;
    public static final int COND_SUNNY  = 1;
    public static final int COND_RAIN   = 2;
    public static final int COND_CLEAR_NIGHT = 3;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final Camera mCamera = new Camera();
    private final Matrix mMatrix = new Matrix();
    private final Handler mHandler = new Handler();

    private String mHourStr = "5";
    private String mMinStr = "39";
    private String mPrevMinStr = "38";
    private String mAmPm = "PM";
    private String mDateStr = "Thu, Dec 3";
    private String mCity = "San Francisco";
    private String mCondText = "Cloudy";
    private int mCondition = COND_CLOUDY;
    private int mTempC = 15;
    private int mHighC = 17;
    private int mLowC = 9;

    private float mFlipProgress = 1.0f; // < 1.0 during split-flap animation
    private long mFlipStartMs = 0L;
    private static final long FLIP_DURATION_MS = 380L;

    private final Runnable mTickRunnable = new Runnable() {
        @Override
        public void run() {
            updateClock(true);
            mHandler.postDelayed(this, 1000L);
        }
    };

    private final Runnable mAnimRunnable = new Runnable() {
        @Override
        public void run() {
            long elapsed = System.currentTimeMillis() - mFlipStartMs;
            mFlipProgress = Math.min(1.0f, elapsed / (float) FLIP_DURATION_MS);
            invalidate();
            if (mFlipProgress < 1.0f) {
                mHandler.postDelayed(this, 16L);
            }
        }
    };

    public FlipClockWeatherView(Context context) {
        super(context);
        updateClock(false);
        setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerFlipDemo();
                fetchLiveWeatherAsync();
            }
        });
        setOnLongClickListener(new OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                cycleWeatherCondition();
                return true;
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateClock(false);
        mHandler.removeCallbacks(mTickRunnable);
        mHandler.postDelayed(mTickRunnable, 1000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mHandler.removeCallbacks(mTickRunnable);
        mHandler.removeCallbacks(mAnimRunnable);
    }

    public void triggerFlipDemo() {
        mPrevMinStr = mMinStr;
        mFlipStartMs = System.currentTimeMillis();
        mFlipProgress = 0.0f;
        mHandler.removeCallbacks(mAnimRunnable);
        mHandler.post(mAnimRunnable);
    }

    public void cycleWeatherCondition() {
        mCondition = (mCondition + 1) % 4;
        if (mCondition == COND_CLOUDY) {
            mCondText = "Cloudy"; mTempC = 15; mHighC = 17; mLowC = 9;
        } else if (mCondition == COND_SUNNY) {
            mCondText = "Mostly Sunny"; mTempC = 22; mHighC = 24; mLowC = 13;
        } else if (mCondition == COND_RAIN) {
            mCondText = "Light Rain"; mTempC = 12; mHighC = 14; mLowC = 8;
        } else {
            mCondText = "Clear"; mTempC = 11; mHighC = 16; mLowC = 7;
        }
        invalidate();
    }

    private void updateClock(boolean animateOnChange) {
        Calendar cal = Calendar.getInstance();
        boolean is24 = DateFormat.is24HourFormat(getContext());
        int hour = is24 ? cal.get(Calendar.HOUR_OF_DAY) : cal.get(Calendar.HOUR);
        if (!is24 && hour == 0) hour = 12;
        int min = cal.get(Calendar.MINUTE);
        String newHour = String.valueOf(hour);
        String newMin = String.format(Locale.US, "%02d", min);
        mAmPm = is24 ? "" : (cal.get(Calendar.AM_PM) == Calendar.AM ? "AM" : "PM");
        mDateStr = new SimpleDateFormat("EEE, MMM d", Locale.US).format(cal.getTime());

        if (animateOnChange && (!newMin.equals(mMinStr) || !newHour.equals(mHourStr))) {
            mPrevMinStr = mMinStr;
            mHourStr = newHour;
            mMinStr = newMin;
            triggerFlipDemo();
        } else {
            mHourStr = newHour;
            mMinStr = newMin;
            invalidate();
        }
    }

    private void fetchLiveWeatherAsync() {
        mCondText = "Updating...";
        invalidate();
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL("https://api.open-meteo.com/v1/forecast?latitude=37.77&longitude=-122.42&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1");
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(3500);
                    conn.setReadTimeout(3500);
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    JSONObject root = new JSONObject(sb.toString());
                    JSONObject cur = root.getJSONObject("current");
                    JSONObject daily = root.getJSONObject("daily");
                    final int t = (int) Math.round(cur.getDouble("temperature_2m"));
                    final int wcode = cur.getInt("weather_code");
                    final int hi = (int) Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0));
                    final int lo = (int) Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0));
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            mTempC = t;
                            mHighC = hi;
                            mLowC = lo;
                            if (wcode >= 51) {
                                mCondition = COND_RAIN; mCondText = "Showers";
                            } else if (wcode >= 2) {
                                mCondition = COND_CLOUDY; mCondText = "Cloudy";
                            } else {
                                mCondition = COND_SUNNY; mCondText = "Clear";
                            }
                            invalidate();
                        }
                    });
                } catch (Exception ignored) {
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if ("Updating...".equals(mCondText)) {
                                mCondText = mCondition == COND_CLOUDY ? "Cloudy" : "Offline";
                                invalidate();
                            }
                        }
                    });
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float padX = 12f * d;
        float gap = 10f * d;
        float cardW = (w - 2f * padX - gap) * 0.5f;
        float cardTop = 6f * d;
        float cardH = Math.min(108f * d, h * 0.57f);
        float radius = 9f * d;

        float leftCardX = padX;
        float rightCardX = padX + cardW + gap;

        // Weather bar tucked directly beneath the flip cards
        float barTop = cardTop + cardH - 4f * d;
        float barH = 54f * d;
        mRect.set(padX, barTop, w - padX, barTop + barH);
        mPaint.setShader(new LinearGradient(0, barTop, 0, barTop + barH,
            0xC81A1F28, 0xDC0B0E14, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, 8f * d, 8f * d, mPaint);
        mPaint.setShader(null);

        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1f * d);
        mPaint.setColor(0x55FFFFFF);
        canvas.drawRoundRect(mRect, 8f * d, 8f * d, mPaint);
        mPaint.setStyle(Paint.Style.FILL);

        // Weather text on left & right of bar
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(12.5f * d);
        mTextPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(mCity, padX + 10f * d, barTop + 22f * d, mTextPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setColor(0xFFD0D8E0);
        mTextPaint.setTextSize(11f * d);
        canvas.drawText(mCondText, padX + 10f * d, barTop + 39f * d, mTextPaint);

        // Date, Temp, H/L on right
        mTextPaint.setTextAlign(Paint.Align.RIGHT);
        mTextPaint.setColor(0xFFCED6E0);
        mTextPaint.setTextSize(10.5f * d);
        canvas.drawText(mDateStr, w - padX - 10f * d, barTop + 18f * d, mTextPaint);

        mTextPaint.setTypeface(Typeface.DEFAULT);
        mTextPaint.setColor(0xFFFFFFFF);
        mTextPaint.setTextSize(22f * d);
        canvas.drawText(mTempC + "\u00B0", w - padX - 44f * d, barTop + 44f * d, mTextPaint);

        mTextPaint.setColor(0xFFC2CAD4);
        mTextPaint.setTextSize(10f * d);
        canvas.drawText("H: " + mHighC + "\u00B0", w - padX - 10f * d, barTop + 33f * d, mTextPaint);
        canvas.drawText("L: " + mLowC + "\u00B0", w - padX - 10f * d, barTop + 45f * d, mTextPaint);

        // Draw Left (Hour) & Right (Minute) Split-Flap Cards
        drawFlipCard(canvas, leftCardX, cardTop, cardW, cardH, radius, mHourStr, mHourStr, mAmPm, 1.0f, d);
        drawFlipCard(canvas, rightCardX, cardTop, cardW, cardH, radius, mPrevMinStr, mMinStr, "", mFlipProgress, d);

        // Overlapping signature Sense 3.5 weather illustration between cards and weather bar
        drawOverlappingWeather(canvas, w * 0.5f, cardTop + cardH + 2f * d, d);
    }

    private void drawFlipCard(Canvas canvas, float x, float y, float w, float h, float r,
                              String prevText, String text, String cornerTag, float anim, float d) {
        float midY = y + h * 0.5f;

        // Drop shadow
        mRect.set(x - 1f * d, y + 2f * d, x + w + 1f * d, y + h + 4f * d);
        mPaint.setColor(0x66000000);
        canvas.drawRoundRect(mRect, r, r, mPaint);

        // Base full card background (top glossy white, bottom silver-gray)
        mRect.set(x, y, x + w, y + h);
        mPaint.setShader(new LinearGradient(0, y, 0, y + h,
            new int[] { 0xFFFFFFFF, 0xFFF2F4F7, 0xFFDCE0E6, 0xFFC8CDD5 },
            new float[] { 0.0f, 0.49f, 0.51f, 1.0f },
            Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setShader(null);

        // Digit metrics
        mTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mTextPaint.setTextSize(h * 0.78f);
        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setColor(0xFF14171C);
        Paint.FontMetrics fm = mTextPaint.getFontMetrics();
        float textBaseline = midY - (fm.ascent + fm.descent) * 0.5f;

        if (anim >= 0.999f) {
            canvas.drawText(text, x + w * 0.5f, textBaseline, mTextPaint);
        } else {
            // Top static half shows NEW digit; bottom static half shows OLD until anim > 0.5
            canvas.save();
            canvas.clipRect(x, y, x + w, midY);
            canvas.drawText(text, x + w * 0.5f, textBaseline, mTextPaint);
            canvas.restore();

            canvas.save();
            canvas.clipRect(x, midY, x + w, y + h);
            canvas.drawText(anim < 0.5f ? prevText : text, x + w * 0.5f, textBaseline, mTextPaint);
            canvas.restore();

            // 3D folding flap via Camera
            canvas.save();
            float deg = anim < 0.5f ? (-anim * 180f) : ((1.0f - anim) * 180f);
            mCamera.save();
            mCamera.rotateX(deg);
            mCamera.getMatrix(mMatrix);
            mCamera.restore();
            mMatrix.preTranslate(-(x + w * 0.5f), -midY);
            mMatrix.postTranslate(x + w * 0.5f, midY);
            canvas.concat(mMatrix);
            if (anim < 0.5f) {
                canvas.clipRect(x, y, x + w, midY);
                mPaint.setColor(0xFFF6F8FA);
                canvas.drawRoundRect(mRect, r, r, mPaint);
                canvas.drawText(prevText, x + w * 0.5f, textBaseline, mTextPaint);
            } else {
                canvas.clipRect(x, midY, x + w, y + h);
                mPaint.setColor(0xFFDADFE5);
                canvas.drawRoundRect(mRect, r, r, mPaint);
                canvas.drawText(text, x + w * 0.5f, textBaseline, mTextPaint);
            }
            canvas.restore();
        }

        // AM / PM indicator
        if (cornerTag != null && cornerTag.length() > 0) {
            mTextPaint.setTextAlign(Paint.Align.LEFT);
            mTextPaint.setTextSize(11f * d);
            mTextPaint.setColor(0xFF333840);
            canvas.drawText(cornerTag, x + 7f * d, y + h - 8f * d, mTextPaint);
        }

        // Crisp center split-flap hinge + side rivets
        mPaint.setColor(0x88383E48);
        canvas.drawRect(x + 2f * d, midY - 0.8f * d, x + w - 2f * d, midY + 0.8f * d, mPaint);
        mPaint.setColor(0x99FFFFFF);
        canvas.drawRect(x + 2f * d, midY + 0.8f * d, x + w - 2f * d, midY + 1.6f * d, mPaint);

        mPaint.setColor(0xFF5C626B);
        canvas.drawRect(x + 2f * d, midY - 4f * d, x + 5f * d, midY + 4f * d, mPaint);
        canvas.drawRect(x + w - 5f * d, midY - 4f * d, x + w - 2f * d, midY + 4f * d, mPaint);

        // Card outer border
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(1f * d);
        mPaint.setColor(0x5522262C);
        canvas.drawRoundRect(mRect, r, r, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
    }

    private void drawOverlappingWeather(Canvas canvas, float cx, float cy, float d) {
        if (mCondition == COND_SUNNY) {
            mPaint.setShader(new RadialGradient(cx, cy - 6f * d, 30f * d,
                new int[] { 0xFFFFF6A0, 0xFFFFB818, 0x00FF9800 },
                new float[] { 0.0f, 0.55f, 1.0f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy - 6f * d, 30f * d, mPaint);
            mPaint.setShader(null);
            drawCloud(canvas, cx + 10f * d, cy + 5f * d, 0.72f * d);
            return;
        }
        if (mCondition == COND_CLEAR_NIGHT) {
            mPaint.setShader(new RadialGradient(cx, cy - 4f * d, 24f * d,
                0x66B0D4FF, 0x00B0D4FF, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy - 4f * d, 24f * d, mPaint);
            mPaint.setShader(null);
            Path moon = new Path();
            moon.addCircle(cx, cy - 4f * d, 14f * d, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(cx + 6f * d, cy - 8f * d, 12f * d, Path.Direction.CW);
            mPaint.setColor(0xFFEAF2FF);
            canvas.drawPath(moon, mPaint);
            mPaint.setColor(0xFF202A3A);
            canvas.drawPath(cut, mPaint);
            return;
        }
        // Fluffy 3D Sense cloud (and raindrops if rain)
        drawCloud(canvas, cx, cy, 1.0f * d);
        if (mCondition == COND_RAIN) {
            mPaint.setColor(0xCC70C8FF);
            mPaint.setStrokeWidth(2.2f * d);
            for (int i = -2; i <= 2; i++) {
                float rx = cx + i * 9f * d;
                float ry = cy + 16f * d + (Math.abs(i) % 2) * 4f * d;
                canvas.drawLine(rx, ry, rx - 3f * d, ry + 8f * d, mPaint);
            }
        }
    }

    private void drawCloud(Canvas canvas, float cx, float cy, float s) {
        // Soft shadow under cloud onto weather bar
        mPaint.setShader(new RadialGradient(cx, cy + 12f * s, 38f * s,
            0x66000000, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy + 12f * s, 38f * s, mPaint);
        mPaint.setShader(null);

        float[][] puffs = {
            { -18f,  3f, 16f },
            {  18f,  4f, 15f },
            {  -6f, -7f, 19f },
            {  10f, -4f, 16f },
            {   0f,  5f, 18f },
        };
        for (int i = 0; i < puffs.length; i++) {
            float px = cx + puffs[i][0] * s;
            float py = cy + puffs[i][1] * s;
            float pr = puffs[i][2] * s;
            mPaint.setShader(new RadialGradient(px - pr * 0.25f, py - pr * 0.35f, pr * 1.25f,
                new int[] { 0xFFFFFFFF, 0xFFE9EEF4, 0xFFB8C2CE },
                new float[] { 0.0f, 0.58f, 1.0f }, Shader.TileMode.CLAMP));
            canvas.drawCircle(px, py, pr, mPaint);
        }
        mPaint.setShader(null);
    }
}
