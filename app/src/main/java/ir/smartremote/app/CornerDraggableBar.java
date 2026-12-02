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
 * Floating remote bar (FAB-style, semi-transparent) that can be dragged
 * horizontally and vertically and always snaps to the nearest screen corner.
 * When docked to a bottom corner the bar becomes horizontal; otherwise vertical.
 */
public class CornerDraggableBar extends LinearLayout {

    public interface DragListener {
        void onDragStarted();
        void onDockSettled(boolean dockedRight, boolean dockedBottom, boolean horizontal);
    }

    private final int touchSlop;
    private final int minFlingVelocity;
    private int edgeMarginPx;

    private DragListener dragListener;
    private VelocityTracker velocityTracker;
    private float downRawX;
    private float downRawY;
    private float startTranslationX;
    private float startTranslationY;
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
                startTranslationY = getTranslationY();
                isDragging = false;
                touchDownHandled = true;
                resetVelocityTracker(ev);
                return false;

            case MotionEvent.ACTION_MOVE:
                if (!touchDownHandled) return false;
                trackVelocity(ev);
                float dx = ev.getRawX() - downRawX;
                float dy = ev.getRawY() - downRawY;
                if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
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
                startTranslationY = getTranslationY();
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
                    if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                        beginDrag();
                    } else {
                        return true;
                    }
                }
                updateDragPosition(dx, dy);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDownHandled = false;
                if (isDragging) {
                    trackVelocity(ev);
                    finishDrag();
                    isDragging = false;
                } else if (Math.abs(getTranslationX()) > 0.5f || Math.abs(getTranslationY()) > 0.5f) {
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

    private void updateDragPosition(float dx, float dy) {
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        int parentW = parent.getWidth();
        int parentH = parent.getHeight();
        int myW = getWidth();
        int myH = getHeight();
        if (parentW <= 0 || parentH <= 0 || myW <= 0 || myH <= 0) return;

        float minTx = edgeMarginPx - getLeft();
        float maxTx = (parentW - edgeMarginPx - myW) - getLeft();
        if (minTx > maxTx) {
            float tmp = minTx;
            minTx = maxTx;
            maxTx = tmp;
        }
        float minTy = edgeMarginPx - getTop();
        float maxTy = (parentH - edgeMarginPx - myH) - getTop();
        if (minTy > maxTy) {
            float tmp = minTy;
            minTy = maxTy;
            maxTy = tmp;
        }
        float clampedX = Math.max(minTx, Math.min(maxTx, startTranslationX + dx));
        float clampedY = Math.max(minTy, Math.min(maxTy, startTranslationY + dy));
        setTranslationX(clampedX);
        setTranslationY(clampedY);
    }

    private void finishDrag() {
        if (!(getParent() instanceof View)) {
            setTranslationX(0f);
            setTranslationY(0f);
            return;
        }
        View parent = (View) getParent();
        int parentW = parent.getWidth();
        int parentH = parent.getHeight();
        int myW = getWidth();
        int myH = getHeight();
        if (parentW <= 0 || parentH <= 0 || myW <= 0 || myH <= 0) {
            setTranslationX(0f);
            setTranslationY(0f);
            return;
        }

        float vx = 0f;
        float vy = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000);
            vx = velocityTracker.getXVelocity();
            vy = velocityTracker.getYVelocity();
        }

        float minTx = edgeMarginPx - getLeft();
        float maxTx = (parentW - edgeMarginPx - myW) - getLeft();
        float minTy = edgeMarginPx - getTop();
        float maxTy = (parentH - edgeMarginPx - myH) - getTop();
        float currentCenterX = getLeft() + getTranslationX() + (myW / 2f);
        float currentCenterY = getTop() + getTranslationY() + (myH / 2f);

        final boolean targetRight;
        if (Math.abs(vx) >= minFlingVelocity) {
            targetRight = vx > 0f;
        } else {
            targetRight = currentCenterX >= (parentW / 2f);
        }
        final boolean targetBottom;
        if (Math.abs(vy) >= minFlingVelocity) {
            targetBottom = vy > 0f;
        } else {
            targetBottom = currentCenterY >= (parentH / 2f);
        }

        float targetTx = targetRight ? maxTx : minTx;
        float targetTy = targetBottom ? maxTy : minTy;
        boolean horizontal = targetBottom;

        animate()
                .translationX(targetTx)
                .translationY(targetTy)
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    setTranslationX(0f);
                    setTranslationY(0f);
                    if (dragListener != null) {
                        dragListener.onDockSettled(targetRight, targetBottom, horizontal);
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
