package com.n72.sense.rosie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.opengl.GLSurfaceView;
import android.opengl.GLU;
import android.opengl.GLUtils;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Genuine OpenGL ES 1.1 3D Spinning Carousel for HTC Sense 3.5 Rosie.
 * Captures the 5 home panels into 256x512 textures and spins them on a 3D ring.
 */
public final class CarouselOverlayView extends GLSurfaceView implements GLSurfaceView.Renderer {
    public interface Callback {
        void onCarouselSettled(int pageIndex);
    }

    private final Callback mCallback;
    private final Handler mUiHandler = new Handler();
    private final FloatBuffer mVertBuf;
    private final FloatBuffer mTexBuf;

    private final Object mLock = new Object();
    private Bitmap[] mPanelBitmaps;
    private boolean mTexturesDirty = false;
    private final int[] mTexIds = new int[5];

    private float mAngleDeg = 0f;     // 72 deg per panel
    private float mVelDegPerSec = 0f;
    private boolean mDragging = false;
    private boolean mSettling = false;
    private boolean mHoldingSettle = false;
    private float mSettleHoldSec = 0f;
    private float mZoom = 0.86f;
    private long mLastFrameNs = 0L;

    private float mDownX;
    private float mLastX;
    private VelocityTracker mTracker;

    public CarouselOverlayView(Context context, Callback cb) {
        super(context);
        mCallback = cb;
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        getHolder().setFormat(PixelFormat.RGBX_8888);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);

        float[] verts = {
            -0.55f, -0.82f, 0f,
             0.55f, -0.82f, 0f,
            -0.55f,  0.82f, 0f,
             0.55f,  0.82f, 0f,
        };
        float[] uvs = {
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f,
        };
        mVertBuf = ByteBuffer.allocateDirect(verts.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        mVertBuf.put(verts).position(0);

        mTexBuf = ByteBuffer.allocateDirect(uvs.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        mTexBuf.put(uvs).position(0);
    }

    private static float clampVel(float v) {
        if (v > 540f) return 540f;
        if (v < -540f) return -540f;
        return v;
    }

    public void showWithPanels(Bitmap[] bitmaps, int currentPage, float initialVelDeg) {
        synchronized (mLock) {
            recycleBitmaps(mPanelBitmaps);
            mPanelBitmaps = bitmaps;
            mTexturesDirty = true;
            mAngleDeg = currentPage * 72f;
            mVelDegPerSec = clampVel(initialVelDeg);
            mDragging = false;
            mSettling = true;
            mHoldingSettle = false;
            mSettleHoldSec = 0f;
            mZoom = 0.86f;
            mLastFrameNs = 0L;
        }
        setVisibility(View.VISIBLE);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
        onResume();
    }

    public void hideAndRelease() {
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        setVisibility(View.GONE);
        onPause();
        synchronized (mLock) {
            mDragging = false;
            mSettling = false;
            mHoldingSettle = false;
            mLastFrameNs = 0L;
            recycleBitmaps(mPanelBitmaps);
            mPanelBitmaps = null;
        }
    }

    private static void recycleBitmaps(Bitmap[] bmps) {
        if (bmps == null) return;
        for (int i = 0; i < bmps.length; i++) {
            if (bmps[i] != null && !bmps[i].isRecycled()) {
                bmps[i].recycle();
            }
            bmps[i] = null;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (mTracker == null) mTracker = VelocityTracker.obtain();
        mTracker.addMovement(event);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            synchronized (mLock) {
                mDragging = true;
                mSettling = false;
                mHoldingSettle = false;
                mSettleHoldSec = 0f;
                mVelDegPerSec = 0f;
                mLastFrameNs = 0L;
            }
            mDownX = event.getX();
            mLastX = mDownX;
            setRenderMode(RENDERMODE_CONTINUOUSLY);
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - mLastX;
            mLastX = event.getX();
            float deltaDeg = -(dx / Math.max(1f, getWidth())) * 110f;
            synchronized (mLock) {
                mAngleDeg += deltaDeg;
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mTracker.computeCurrentVelocity(1000);
            float vx = mTracker.getXVelocity();
            mTracker.recycle();
            mTracker = null;
            if (Math.abs(event.getX() - mDownX) < 12f && Math.abs(vx) < 150f) {
                int page;
                synchronized (mLock) {
                    mDragging = false;
                    mSettling = false;
                    mHoldingSettle = false;
                    mVelDegPerSec = 0f;
                    page = (((Math.round(mAngleDeg / 72f)) % 5) + 5) % 5;
                    mAngleDeg = page * 72f;
                }
                settleNow(page);
            } else {
                float vel = clampVel(-(vx / Math.max(1f, getWidth())) * 150f);
                synchronized (mLock) {
                    mDragging = false;
                    mVelDegPerSec = vel;
                    mSettling = true;
                    mHoldingSettle = false;
                    mSettleHoldSec = 0f;
                    mLastFrameNs = 0L;
                }
                setRenderMode(RENDERMODE_CONTINUOUSLY);
            }
            return true;
        }
        return true;
    }

    private void settleNow(final int page) {
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mCallback != null) mCallback.onCarouselSettled(page);
            }
        });
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        gl.glClearColor(0.06f, 0.08f, 0.12f, 1.0f);
        gl.glEnable(GL10.GL_TEXTURE_2D);
        gl.glDisable(GL10.GL_DEPTH_TEST);
        gl.glDisable(GL10.GL_BLEND);
        gl.glGenTextures(5, mTexIds, 0);
        for (int i = 0; i < 5; i++) {
            gl.glBindTexture(GL10.GL_TEXTURE_2D, mTexIds[i]);
            gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_MIN_FILTER, GL10.GL_LINEAR);
            gl.glTexParameterx(GL10.GL_TEXTURE_2D, GL10.GL_TEXTURE_MAG_FILTER, GL10.GL_LINEAR);
        }
        synchronized (mLock) {
            mTexturesDirty = true;
        }
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        gl.glViewport(0, 0, width, height);
        gl.glMatrixMode(GL10.GL_PROJECTION);
        gl.glLoadIdentity();
        float aspect = (float) width / Math.max(1, height);
        GLU.gluPerspective(gl, 46f, aspect, 0.5f, 20f);
        gl.glMatrixMode(GL10.GL_MODELVIEW);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        float angle;
        float zoom;
        int settlePage = -1;
        Bitmap[] uploadBmps = null;

        synchronized (mLock) {
            float dt;
            if (mLastFrameNs == 0L) {
                dt = 0.016f;
            } else {
                dt = Math.min(0.05f, Math.max(0.001f, (now - mLastFrameNs) / 1e9f));
            }
            mLastFrameNs = now;

            if (mZoom < 1f) {
                mZoom += (1f - mZoom) * Math.min(1f, dt * 16f);
                if (1f - mZoom < 0.005f) mZoom = 1f;
            }

            if (!mDragging && mSettling) {
                if (mHoldingSettle) {
                    mSettleHoldSec += dt;
                    if (mSettleHoldSec >= 0.14f) {
                        mSettling = false;
                        mHoldingSettle = false;
                        settlePage = (((Math.round(mAngleDeg / 72f)) % 5) + 5) % 5;
                        mAngleDeg = settlePage * 72f;
                    }
                } else if (Math.abs(mVelDegPerSec) >= 55f) {
                    mAngleDeg += mVelDegPerSec * dt;
                    mVelDegPerSec *= (float) Math.pow(0.16, dt);
                } else {
                    float target = Math.round(mAngleDeg / 72f) * 72f;
                    float diff = target - mAngleDeg;
                    mVelDegPerSec += (diff * 45f - mVelDegPerSec * 13f) * dt;
                    mAngleDeg += mVelDegPerSec * dt;
                    diff = target - mAngleDeg;
                    if (Math.abs(diff) < 0.3f && Math.abs(mVelDegPerSec) < 5f) {
                        mAngleDeg = target;
                        mVelDegPerSec = 0f;
                        mHoldingSettle = true;
                        mSettleHoldSec = 0f;
                    }
                }
            }

            if (mTexturesDirty && mPanelBitmaps != null) {
                uploadBmps = mPanelBitmaps;
                mTexturesDirty = false;
            }
            angle = mAngleDeg;
            zoom = mZoom;
        }

        if (settlePage >= 0) {
            settleNow(settlePage);
        }

        if (uploadBmps != null) {
            for (int i = 0; i < 5 && i < uploadBmps.length; i++) {
                Bitmap b = uploadBmps[i];
                if (b != null && !b.isRecycled()) {
                    gl.glBindTexture(GL10.GL_TEXTURE_2D, mTexIds[i]);
                    GLUtils.texImage2D(GL10.GL_TEXTURE_2D, 0, b, 0);
                }
            }
        }

        gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
        gl.glEnableClientState(GL10.GL_VERTEX_ARRAY);
        gl.glEnableClientState(GL10.GL_TEXTURE_COORD_ARRAY);
        gl.glVertexPointer(3, GL10.GL_FLOAT, 0, mVertBuf);
        gl.glTexCoordPointer(2, GL10.GL_FLOAT, 0, mTexBuf);

        float radius = 1.55f * zoom;
        float zOff = -3.65f - (1f - zoom) * 1.4f;
        final float[] panelTheta = new float[5];
        final float[] panelX = new float[5];
        final float[] panelZ = new float[5];
        final float[] panelCos = new float[5];
        final int[] order = { 0, 1, 2, 3, 4 };
        for (int i = 0; i < 5; i++) {
            float thetaDeg = ((i * 72f - angle) % 360f + 540f) % 360f - 180f;
            double rad = Math.toRadians(thetaDeg);
            panelTheta[i] = thetaDeg;
            panelX[i] = (float) Math.sin(rad) * radius;
            panelZ[i] = (float) Math.cos(rad) * radius + zOff;
            panelCos[i] = (float) Math.cos(rad);
        }
        // Sort back-to-front by z ascending for clean painter's order
        for (int i = 0; i < 4; i++) {
            for (int j = i + 1; j < 5; j++) {
                if (panelZ[order[j]] < panelZ[order[i]]) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }
        for (int k = 0; k < 5; k++) {
            int i = order[k];
            gl.glLoadIdentity();
            gl.glTranslatef(panelX[i], 0.04f, panelZ[i]);
            gl.glRotatef(panelTheta[i] * 0.85f, 0f, 1f, 0f);

            float depthFade = 0.55f + 0.45f * Math.max(0f, panelCos[i]);
            gl.glColor4f(depthFade, depthFade, depthFade, 1.0f);
            gl.glBindTexture(GL10.GL_TEXTURE_2D, mTexIds[i]);
            gl.glDrawArrays(GL10.GL_TRIANGLE_STRIP, 0, 4);
        }

        gl.glDisableClientState(GL10.GL_VERTEX_ARRAY);
        gl.glDisableClientState(GL10.GL_TEXTURE_COORD_ARRAY);
    }
}
