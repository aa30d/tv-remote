package ir.smartremote.app;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

/**
 * Floating remote bar that can be dragged anywhere and always sticks to the
 * closest screen edge (left / right / top / bottom).
 *
 * <ul>
 *     <li>Left &amp; right edges keep the bar vertical, top &amp; bottom make it horizontal.</li>
 *     <li>When the nearest edge family changes mid-drag the host plays a FLIP
 *     animation (scale + translate) from the previous rect to the new one.</li>
 *     <li>On release the bar snaps flush against the chosen edge and keeps its
 *     position along that edge.</li>
 * </ul>
 */
public class CornerDraggableBar extends LinearLayout {

    public static final int EDGE_LEFT = 0;
    public static final int EDGE_RIGHT = 1;
    public static final int EDGE_TOP = 2;
    public static final int EDGE_BOTTOM = 3;

    public interface DragListener {
        void onDragStarted();

        /**
         * The nearest edge family changed: the host must re-anchor the bar
         * (gravity + orientation) and then play the FLIP animation from the
         * supplied rect, calling {@link #finishFlip()} at the end.
         */
        void onEdgeChanged(int edge, boolean horizontal,
                           float firstLeft, float firstTop, int firstWidth, int firstHeight,
                           float touchX, float touchY);

        /** Drag finished and the bar is resting flush against {@code edge}. */
        void onDragSettled(int edge, boolean horizontal);
    }

    private final int touchSlop;
    private final int minFlingVelocity;

    private int edgeMarginPx;
    private DragListener dragListener;

    private VelocityTracker velocityTracker;
    private float downRawX;
    private float downRawY;
    private float lastRawX;
    private float lastRawY;
    private float startTranslationX;
    private float startTranslationY;
    private boolean dragging;
    private boolean touchDownHandled;
    private boolean animating;
    private boolean flipRequested;

    private int edge = EDGE_RIGHT;
    private boolean horizontal;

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
        this.edgeMarginPx = Math.round(10f * context.getResources().getDisplayMetrics().density);
    }

    public void setDragListener(DragListener listener) {
        this.dragListener = listener;
    }

    public void setEdgeMarginPx(int edgeMarginPx) {
        this.edgeMarginPx = edgeMarginPx;
    }

    public int getEdge() {
        return edge;
    }

    public boolean isHorizontal() {
        return horizontal;
    }

    /** Keeps the internal state in sync after a restore / layout change. */
    public void setDockState(int edge, boolean horizontal) {
        this.edge = edge;
        this.horizontal = horizontal;
    }

    public boolean isAnimating() {
        return animating;
    }

    /** Called by the host once the FLIP animation finished. */
    public void finishFlip() {
        animating = false;
        flipRequested = false;
        setPivotX(getWidth() / 2f);
        setPivotY(getHeight() / 2f);
        startTranslationX = getTranslationX();
        startTranslationY = getTranslationY();
        downRawX = lastRawX;
        downRawY = lastRawY;
    }

    /**
     * Places the bar at the given offset along its current edge (px from the
     * edge start), clamped to the parent.
     */
    public void applyAlongOffset(float offsetPx) {
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        if (parent.getWidth() <= 0 || parent.getHeight() <= 0) return;
        if (edge == EDGE_LEFT || edge == EDGE_RIGHT) {
            float max = Math.max(0f, parent.getHeight() - getHeight() - 2 * edgeMarginPx);
            setTranslationY(Math.max(0f, Math.min(offsetPx, max)));
            setTranslationX(0f);
        } else {
            float max = Math.max(0f, parent.getWidth() - getWidth() - 2 * edgeMarginPx);
            setTranslationX(Math.max(0f, Math.min(offsetPx, max)));
            setTranslationY(0f);
        }
    }

    /** Current offset along the edge, clamped to the parent bounds. */
    public float getAlongOffset() {
        return (edge == EDGE_LEFT || edge == EDGE_RIGHT) ? getTranslationY() : getTranslationX();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                stopAnimation();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                lastRawX = downRawX;
                lastRawY = downRawY;
                startTranslationX = getTranslationX();
                startTranslationY = getTranslationY();
                dragging = false;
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
                stopAnimation();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                lastRawX = downRawX;
                lastRawY = downRawY;
                startTranslationX = getTranslationX();
                startTranslationY = getTranslationY();
                dragging = false;
                touchDownHandled = true;
                resetVelocityTracker(ev);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!touchDownHandled) return false;
                trackVelocity(ev);
                lastRawX = ev.getRawX();
                lastRawY = ev.getRawY();
                if (!dragging) {
                    float dx0 = lastRawX - downRawX;
                    float dy0 = lastRawY - downRawY;
                    if (Math.abs(dx0) > touchSlop || Math.abs(dy0) > touchSlop) {
                        beginDrag();
                    } else {
                        return true;
                    }
                }
                if (animating || flipRequested) return true;
                moveWithTouch(lastRawX, lastRawY);
                maybeFlip(lastRawX, lastRawY);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDownHandled = false;
                if (dragging) {
                    trackVelocity(ev);
                    settle(lastRawX, lastRawY);
                    dragging = false;
                } else {
                    updateEdgeFromTouch(lastRawX, lastRawY);
                }
                recycleVelocityTracker();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private void beginDrag() {
        dragging = true;
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (dragListener != null) {
            dragListener.onDragStarted();
        }
    }

    private void stopAnimation() {
        animate().cancel();
        setScaleX(1f);
        setScaleY(1f);
        animating = false;
        flipRequested = false;
    }

    private void moveWithTouch(float rawX, float rawY) {
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        int w = getWidth();
        int h = getHeight();
        if (pw <= 0 || ph <= 0 || w <= 0 || h <= 0) return;

        float dx = rawX - downRawX;
        float dy = rawY - downRawY;
        float minTx = edgeMarginPx - getLeft();
        float maxTx = (pw - edgeMarginPx - w) - getLeft();
        float minTy = edgeMarginPx - getTop();
        float maxTy = (ph - edgeMarginPx - h) - getTop();
        if (minTx > maxTx) { float t = minTx; minTx = maxTx; maxTx = t; }
        if (minTy > maxTy) { float t = minTy; minTy = maxTy; maxTy = t; }

        setTranslationX(Math.max(minTx, Math.min(maxTx, startTranslationX + dx)));
        setTranslationY(Math.max(minTy, Math.min(maxTy, startTranslationY + dy)));
    }

    private void maybeFlip(float rawX, float rawY) {
        int newEdge = nearestEdge(rawX, rawY);
        boolean newHorizontal = (newEdge == EDGE_TOP || newEdge == EDGE_BOTTOM);
        if (newHorizontal == horizontal && newEdge == edge) return;
        if (newHorizontal == horizontal) {
            // Same family: just remember the edge, layout is the same.
            edge = newEdge;
            return;
        }
        float firstLeft = getLeft() + getTranslationX();
        float firstTop = getTop() + getTranslationY();
        int firstWidth = getWidth();
        int firstHeight = getHeight();
        edge = newEdge;
        horizontal = newHorizontal;
        animating = true;
        flipRequested = true;
        if (dragListener != null) {
            dragListener.onEdgeChanged(edge, horizontal, firstLeft, firstTop,
                    firstWidth, firstHeight, rawX, rawY);
        }
    }

    private void settle(float rawX, float rawY) {
        updateEdgeFromTouch(rawX, rawY);
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        if (parent.getWidth() <= 0 || parent.getHeight() <= 0) return;

        float along = getAlongOffset();
        float maxAlong = (edge == EDGE_LEFT || edge == EDGE_RIGHT)
                ? Math.max(0f, parent.getHeight() - getHeight() - 2 * edgeMarginPx)
                : Math.max(0f, parent.getWidth() - getWidth() - 2 * edgeMarginPx);
        along = Math.max(0f, Math.min(along, maxAlong));

        // Perpendicular offset 0 == flush with the layout edge; the along-axis
        // offset keeps the finger position.
        final float targetTx;
        final float targetTy;
        if (edge == EDGE_LEFT || edge == EDGE_RIGHT) {
            targetTx = 0f;
            targetTy = along;
        } else {
            targetTx = along;
            targetTy = 0f;
        }

        final int settledEdge = edge;
        final boolean settledHorizontal = horizontal;
        animating = true;
        animate()
                .translationX(targetTx)
                .translationY(targetTy)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    animating = false;
                    if (dragListener != null) {
                        dragListener.onDragSettled(settledEdge, settledHorizontal);
                    }
                })
                .start();
    }

    private void updateEdgeFromTouch(float rawX, float rawY) {
        int newEdge = nearestEdge(rawX, rawY);
        edge = newEdge;
        horizontal = (newEdge == EDGE_TOP || newEdge == EDGE_BOTTOM);
    }

    /**
     * Nearest edge to the touch point, measured with the bar's rect so the
     * behaviour stays stable near the corners.
     */
    private int nearestEdge(float rawX, float rawY) {
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        float left = loc[0];
        float top = loc[1];
        float right = left + getWidth();
        float bottom = top + getHeight();
        float centerX = (left + right) / 2f;
        float centerY = (top + bottom) / 2f;

        float distLeft = centerX;
        float distRight = getScreenWidth() - centerX;
        float distTop = centerY;
        float distBottom = getScreenHeight() - centerY;

        float min = Math.min(Math.min(distLeft, distRight), Math.min(distTop, distBottom));
        if (min == distTop) return EDGE_TOP;
        if (min == distBottom) return EDGE_BOTTOM;
        if (min == distLeft) return EDGE_LEFT;
        return EDGE_RIGHT;
    }

    private int getScreenWidth() {
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int getScreenHeight() {
        return getResources().getDisplayMetrics().heightPixels;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (animating || !(getParent() instanceof View)) return;
        // Keep the bar flush with its edge after any re-layout (rotation, size change)
        // while preserving the offset along that edge.
        if (edge == EDGE_LEFT || edge == EDGE_RIGHT) {
            setTranslationX(0f);
            float max = Math.max(0f, ((View) getParent()).getHeight() - getHeight() - 2 * edgeMarginPx);
            setTranslationY(Math.max(0f, Math.min(getTranslationY(), max)));
        } else {
            setTranslationY(0f);
            float max = Math.max(0f, ((View) getParent()).getWidth() - getWidth() - 2 * edgeMarginPx);
            setTranslationX(Math.max(0f, Math.min(getTranslationX(), max)));
        }
    }

    private void resetVelocityTracker(MotionEvent ev) {
        recycleVelocityTracker();
        velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(ev);
    }

    private void trackVelocity(MotionEvent ev) {
        if (velocityTracker != null) velocityTracker.addMovement(ev);
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
