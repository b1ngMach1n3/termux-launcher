package com.termux.app.ime;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** The row of suggested words over the keys, on the keyboard's own glass, in its label colours. */
final class SuggestionStrip extends LinearLayout {

    private final Consumer<String> mPick;
    private final int mColor;

    SuggestionStrip(Context context, int labelColor, Consumer<String> pick) {
        super(context);
        mPick = pick;
        mColor = labelColor;
        setOrientation(HORIZONTAL);
        int h = Math.round(40 * context.getResources().getDisplayMetrics().density);
        setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, h));
        setMinimumHeight(h);
    }

    void show(List<String> words) {
        removeAllViews();
        for (String w : words) {
            TextView v = new TextView(getContext());
            v.setText(w);
            v.setTextColor(mColor);
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            v.setGravity(Gravity.CENTER);
            v.setSingleLine(true);
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setOnClickListener(x -> mPick.accept(w));
            addView(v, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        }
    }
}
