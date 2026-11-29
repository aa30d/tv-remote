package ir.smartremote.app;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

/**
 * Vertical corner remote bar that supports horizontal push/drag gestures
 * to snap between the bottom-left and bottom-right corners of the screen.
 */
public class CornerDraggableBar extends LinearLayout {

    public interface DragListener {
        void onDragStarted();
        void onSideSettled(boolean dockedRight);
    }

    private final int touchSlop;
    private final int minFlingVelocity;
    private int edgeMarginPx;

    private DragListener dragListener;
    private VelocityTracker velocityTracker;
    private float downRawX;
    private float downRawY;
    private float startTranslationX;
    private boolean isDragging = false;
    private boolean touchDownHandled = false;

    public CornerDraggableBar(Context context) {
        this(context, null);
    }

    public CornerDraggableBar(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CornerDraggableBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        ViewConfiguration vc = ViewConfiguration.get(context);
        this.touchSlop = vc.getScaledTouchSlop();
        this.minFlingVelocity = vc.getScaledMinimumFlingVelocity() * 2;
        this.edgeMarginPx = Math.round(12f * context.getResources().getDisplayMetrics().density);
    }

    public void setDragListener(DragListener listener) {
        this.dragListener = listener;
    }

    public void setEdgeMarginPx(int edgeMarginPx) {
        this.edgeMarginPx = edgeMarginPx;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                animate().cancel();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                startTranslationX = getTranslationX();
                isDragging = false;
                touchDownHandled = true;
                resetVelocityTracker(ev);
                return false;

            case MotionEvent.ACTION_MOVE:
                if (!touchDownHandled) return false;
                trackVelocity(ev);
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    beginDrag();
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDownHandled = false;
                recycleVelocityTracker();
                return false;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                animate().cancel();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                startTranslationX = getTranslationX();
                isDragging = false;
                touchDownHandled = true;
                resetVelocityTracker(ev);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!touchDownHandled) return false;
                trackVelocity(ev);
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (!isDragging) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        beginDrag();
                    } else {
                        return true;
                    }
                }
                updateDragPosition(dx);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDownHandled = false;
                if (isDragging) {
                    trackVelocity(ev);
                    finishDrag();
                    isDragging = false;
                } else if (Math.abs(getTranslationX()) > 0.5f) {
                    finishDrag();
                }
                recycleVelocityTracker();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private void beginDrag() {
        isDragging = true;
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (dragListener != null) {
            dragListener.onDragStarted();
        }
    }

    private void updateDragPosition(float dx) {
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        int parentW = parent.getWidth();
        int myW = getWidth();
        if (parentW <= 0 || myW <= 0) return;

        float minTx = edgeMarginPx - getLeft();
        float maxTx = (parentW - edgeMarginPx - myW) - getLeft();
        if (minTx > maxTx) {
            float tmp = minTx;
            minTx = maxTx;
            maxTx = tmp;
        }
        float clamped = Math.max(minTx, Math.min(maxTx, startTranslationX + dx));
        setTranslationX(clamped);
    }

    private void finishDrag() {
        if (!(getParent() instanceof View)) {
            setTranslationX(0f);
            return;
        }
        View parent = (View) getParent();
        int parentW = parent.getWidth();
        int myW = getWidth();
        if (parentW <= 0 || myW <= 0) {
            setTranslationX(0f);
            return;
        }

        float vx = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000);
            vx = velocityTracker.getXVelocity();
        }

        float minTx = edgeMarginPx - getLeft();
        float maxTx = (parentW - edgeMarginPx - myW) - getLeft();
        float currentCenterX = getLeft() + getTranslationX() + (myW / 2f);

        final boolean targetRight;
        if (Math.abs(vx) >= minFlingVelocity) {
            targetRight = vx > 0f;
        } else {
            targetRight = currentCenterX >= (parentW / 2f);
        }

        float targetTx = targetRight ? maxTx : minTx;
        animate()
                .translationX(targetTx)
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    setTranslationX(0f);
                    if (dragListener != null) {
                        dragListener.onSideSettled(targetRight);
                    }
                })
                .start();
    }

    private void resetVelocityTracker(MotionEvent ev) {
        recycleVelocityTracker();
        velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(ev);
    }

    private void trackVelocity(MotionEvent ev) {
        if (velocityTracker != null) {
            velocityTracker.addMovement(ev);
        }
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
