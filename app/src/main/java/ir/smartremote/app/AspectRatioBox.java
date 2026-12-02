package ir.smartremote.app;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * FrameLayout that always keeps a fixed width:height ratio (default 16:9),
 * regardless of rotation or how many times it is re-measured. This replaces
 * the old "post() then set height from width" trick that distorted the cards
 * after a configuration change.
 */
public class AspectRatioBox extends FrameLayout {

    private float widthRatio = 16f;
    private float heightRatio = 9f;

    public AspectRatioBox(Context context) {
        super(context);
    }

    public AspectRatioBox(Context context, AttributeSet attrs) {
        super(context, attrs);
        readAttrs(context, attrs);
    }

    public AspectRatioBox(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        readAttrs(context, attrs);
    }

    private void readAttrs(Context context, AttributeSet attrs) {
        if (attrs == null) return;
        TypedArray ta = context.obtainStyledAttributes(attrs, R.styleable.AspectRatioBox);
        try {
            widthRatio = ta.getFloat(R.styleable.AspectRatioBox_arbWidthRatio, 16f);
            heightRatio = ta.getFloat(R.styleable.AspectRatioBox_arbHeightRatio, 9f);
            if (widthRatio <= 0f) widthRatio = 16f;
            if (heightRatio <= 0f) heightRatio = 9f;
        } finally {
            ta.recycle();
        }
    }

    public void setAspectRatio(float width, float height) {
        if (width <= 0f || height <= 0f) return;
        this.widthRatio = width;
        this.heightRatio = height;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);

        if (widthMode == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int targetHeight = Math.round(widthSize * heightRatio / widthRatio);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(targetHeight, MeasureSpec.EXACTLY);
        super.onMeasure(widthMeasureSpec, childHeightSpec);
        setMeasuredDimension(widthSize, targetHeight);
    }
}
