package com.termux.app.ime;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.widget.FrameLayout;

import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP;

/** The glass under the system keyboard's keys: one colour, rounded at the top like the launcher's. */
final class GlassSheet extends FrameLayout {

    private final Paint mGlass = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mOutline = new Path();
    private final RectF mBounds = new RectF();
    private final float mRadius;

    GlassSheet(Context context) {
        super(context);
        mRadius = TERMUX_APP.DEFAULT_ROUNDED_SURFACE_CORNER_RADIUS_DP
            * context.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        // The glass runs on under the navigation bar; only the keys stop above it.
        setOnApplyWindowInsetsListener((v, insets) -> {
            // Tappable only: in gesture navigation that is 0, so the keys reach the screen's edge.
            int bottom = android.os.Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(android.view.WindowInsets.Type.tappableElement()).bottom
                : insets.getSystemWindowInsetBottom();
            v.setPadding(0, 0, 0, bottom);
            return insets;
        });
    }

    private boolean mRounded = true;

    void setRounded(boolean rounded) {
        if (mRounded == rounded) return;
        mRounded = rounded;
        onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
        invalidate();
    }

    void setGlass(int argb) {
        mGlass.setColor(argb);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        mBounds.set(0, 0, w, h);
        mOutline.reset();
        float r = mRounded ? mRadius : 0f;
        mOutline.addRoundRect(mBounds, new float[] {r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawPath(mOutline, mGlass);
    }
}
