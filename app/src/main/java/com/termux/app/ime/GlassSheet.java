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
            // With the system's strip hidden the keys reach the screen's edge, as the launcher's
            // own keyboard does; otherwise they stop above whatever can still be tapped there.
            int bottom = mNavHidden ? 0 : android.os.Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(android.view.WindowInsets.Type.tappableElement()).bottom
                : insets.getSystemWindowInsetBottom();
            float corner = 0f;
            if (bottom == 0 && android.os.Build.VERSION.SDK_INT >= 31) {
                android.view.RoundedCorner rc =
                    insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT);
                if (rc != null) corner = rc.getRadius();
            }
            v.setPadding(0, 0, 0, bottom);
            if (corner != mScreenCorner) {
                mScreenCorner = corner;
                rebuildOutline();
                invalidate();
            }
            return insets;
        });
    }

    private boolean mNavHidden;
    /** The screen's own bottom corner, which the sheet and its keys follow when they reach it. */
    private float mScreenCorner;

    void setNavHidden(boolean hidden) {
        if (mNavHidden == hidden) return;
        mNavHidden = hidden;
        requestApplyInsets();
    }

    private boolean mRounded = true;

    void setRounded(boolean rounded) {
        if (mRounded == rounded) return;
        mRounded = rounded;
        rebuildOutline();
        invalidate();
    }

    void setGlass(int argb) {
        mGlass.setColor(argb);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        rebuildOutline();
    }

    private void rebuildOutline() {
        mBounds.set(0, 0, getWidth(), getHeight());
        mOutline.reset();
        float r = mRounded ? mRadius : 0f;
        float b = mScreenCorner;
        mOutline.addRoundRect(mBounds, new float[] {r, r, r, r, b, b, b, b}, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawPath(mOutline, mGlass);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        // The keys are cut to the same outline, so the corner keys bend with the screen.
        if (mScreenCorner <= 0f) {
            super.dispatchDraw(canvas);
            return;
        }
        int save = canvas.save();
        canvas.clipPath(mOutline);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }
}
