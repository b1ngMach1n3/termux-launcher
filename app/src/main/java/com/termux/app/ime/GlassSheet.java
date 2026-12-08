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
    }

    void setGlass(int argb) {
        mGlass.setColor(argb);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        mBounds.set(0, 0, w, h);
        mOutline.reset();
        mOutline.addRoundRect(mBounds,
            new float[] {mRadius, mRadius, mRadius, mRadius, 0, 0, 0, 0}, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawPath(mOutline, mGlass);
    }
}
