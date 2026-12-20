package ir.smartremote.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewTreeObserver;

import androidx.appcompat.widget.AppCompatImageView;

/**
 * Full-screen preview image with pinch-to-zoom, one-finger pan and
 * double-tap zoom toggle. The image starts fitted (contain); the user zoom
 * factor is clamped between 1x and {@link #MAX_USER_SCALE}.
 *
 * <p>Matrix convention (same idiom as PhotoView): {@code userMatrix} is a
 * view-space transform applied on top of the fit matrix, built only with
 * {@code post*} calls — {@code postX(N)} means "apply N to the output of the
 * current matrix". The displayed matrix is {@code userMatrix ∘ baseMatrix},
 * composed as {@code set(base); postConcat(user)}.</p>
 */
public class ZoomImageView extends AppCompatImageView {

    private static final float MAX_USER_SCALE = 8f;
    private static final float DOUBLE_TAP_SCALE = 2.5f;

    /** Maps drawable space to view space at "fit" (contain). */
    private final Matrix baseMatrix = new Matrix();
    /** User zoom/pan in view space, applied on top of {@link #baseMatrix}. */
    private final Matrix userMatrix = new Matrix();
    private final Matrix scratch = new Matrix();
    private final float[] matrixValues = new float[9];

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;
    private float userScale = 1f;
    private boolean isScaling = false;
    private float lastTouchX, lastTouchY;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private int lastBaseW = -1, lastBaseH = -1;

    /** Extra single-tap action (e.g. "switch the TV to this channel"). */
    private Runnable onSingleTapListener;

    public ZoomImageView(Context context) {
        this(context, null);
    }

    public ZoomImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                isScaling = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                isScaling = false;
            }
        });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onSingleTapListener != null) {
                    onSingleTapListener.run();
                    return true;
                }
                return false;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (userScale > 1.05f) {
                    resetUserTransform();
                } else {
                    zoomBy(DOUBLE_TAP_SCALE / Math.max(userScale, 0.0001f), e.getX(), e.getY());
                }
                return true;
            }
        });
        // Fit the image once the view is first measured (the drawable may arrive later;
        // setImageDrawable recomputes too). Only react to real size changes so an
        // unrelated layout pass never resets the user's zoom.
        getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                int w = getWidth() - getPaddingLeft() - getPaddingRight();
                int h = getHeight() - getPaddingTop() - getPaddingBottom();
                if (w > 0 && h > 0 && (w != lastBaseW || h != lastBaseH)) {
                    recomputeBaseMatrix();
                }
            }
        });
    }

    /** Invoked on a confirmed single tap (never while pinching or double-tapping). */
    public void setOnSingleTapListener(Runnable listener) {
        this.onSingleTapListener = listener;
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        recomputeBaseMatrix();
    }

    @Override
    public void setImageResource(int resId) {
        super.setImageResource(resId);
        recomputeBaseMatrix();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        recomputeBaseMatrix();
    }

    /** Recomputes the fit-center base matrix and resets the user zoom. */
    private void recomputeBaseMatrix() {
        Drawable d = getDrawable();
        int vw = getWidth() - getPaddingLeft() - getPaddingRight();
        int vh = getHeight() - getPaddingTop() - getPaddingBottom();
        lastBaseW = vw;
        lastBaseH = vh;
        if (d == null || vw <= 0 || vh <= 0) return;
        float dw = d.getIntrinsicWidth();
        float dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;

        baseMatrix.reset();
        float scale = Math.min(vw / dw, vh / dh);
        baseMatrix.postScale(scale, scale);
        baseMatrix.postTranslate(
                (vw - dw * scale) / 2f + getPaddingLeft(),
                (vh - dh * scale) / 2f + getPaddingTop());
        userMatrix.reset();
        userScale = 1f;
        applyMatrix();
    }

    /** display = user ∘ base (base first — the fit — then the user's zoom/pan). */
    private void applyMatrix() {
        scratch.set(baseMatrix);
        scratch.postConcat(userMatrix);
        setImageMatrix(scratch);
    }

    /** Multiplies the user zoom by {@code factor} keeping view point (fx,fy) fixed. */
    private void zoomBy(float factor, float fx, float fy) {
        if (getDrawable() == null) return;
        float newScale = clamp(userScale * factor, 1f, MAX_USER_SCALE);
        factor = newScale / Math.max(userScale, 0.0001f);
        if (Math.abs(factor - 1f) < 0.0001f) return;
        userScale = newScale;
        // Scale about the view-space focal point, applied on top of the current
        // user transform (same idiom as PhotoView).
        userMatrix.postScale(factor, factor, fx, fy);
        clampUserMatrix();
        applyMatrix();
    }

    private void resetUserTransform() {
        userMatrix.reset();
        userScale = 1f;
        applyMatrix();
    }

    /**
     * Clamps the composite matrix so the scaled image cannot leave the view
     * (edges stick to the view borders) and recenters it when smaller than the view.
     */
    private void clampUserMatrix() {
        Drawable d = getDrawable();
        int vw = getWidth() - getPaddingLeft() - getPaddingRight();
        int vh = getHeight() - getPaddingTop() - getPaddingBottom();
        if (d == null || vw <= 0 || vh <= 0) return;

        scratch.set(baseMatrix);
        scratch.postConcat(userMatrix);
        RectF rect = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        scratch.mapRect(rect);

        float dx = 0f, dy = 0f;
        if (rect.width() <= vw) {
            dx = (vw - rect.width()) / 2f - rect.left + getPaddingLeft();
        } else if (rect.left > getPaddingLeft()) {
            dx = getPaddingLeft() - rect.left;
        } else if (rect.right < vw + getPaddingLeft()) {
            dx = vw + getPaddingLeft() - rect.right;
        }
        if (rect.height() <= vh) {
            dy = (vh - rect.height()) / 2f - rect.top + getPaddingTop();
        } else if (rect.top > getPaddingTop()) {
            dy = getPaddingTop() - rect.top;
        } else if (rect.bottom < vh + getPaddingTop()) {
            dy = vh + getPaddingTop() - rect.bottom;
        }
        if (dx != 0f || dy != 0f) {
            userMatrix.postTranslate(dx, dy);
        }

        // Guard against float drift: re-extract the user scale and keep it in sync.
        userMatrix.getValues(matrixValues);
        userScale = clamp((float) Math.sqrt(
                matrixValues[Matrix.MSCALE_X] * matrixValues[Matrix.MSCALE_X]
                        + matrixValues[Matrix.MSKEW_Y] * matrixValues[Matrix.MSKEW_Y]), 1f, MAX_USER_SCALE);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                activePointerId = event.getPointerId(0);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!isScaling && activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    int idx = event.findPointerIndex(activePointerId);
                    if (idx >= 0) {
                        float x = event.getX(idx);
                        float y = event.getY(idx);
                        float dx = x - lastTouchX;
                        float dy = y - lastTouchY;
                        if (userScale > 1.001f && (dx != 0f || dy != 0f)) {
                            userMatrix.postTranslate(dx, dy);
                            clampUserMatrix();
                            applyMatrix();
                        }
                        lastTouchX = x;
                        lastTouchY = y;
                    }
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                int pointerIndex = event.getActionIndex();
                if (event.getPointerId(pointerIndex) == activePointerId) {
                    int newIndex = pointerIndex == 0 ? 1 : 0;
                    lastTouchX = event.getX(newIndex);
                    lastTouchY = event.getY(newIndex);
                    activePointerId = event.getPointerId(newIndex);
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                break;
            default:
                break;
        }
        return true;
    }
}
