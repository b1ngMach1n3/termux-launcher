package com.termux.app.branding;

import android.content.Context;
import android.graphics.Typeface;

import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import com.termux.R;

import java.lang.reflect.Field;

/**
 * t3x0's pixel face (branding/t3x0-font) as the process's default font. The theme gives it to
 * every text view; the many views that draw their own text ask Android for its default face,
 * so that is pointed at t3x0 too.
 * shortcut: rewrites Typeface.DEFAULT, DEFAULT_BOLD and SANS_SERIF by reflection; if a later
 * Android refuses, those views keep the system face and only the theme's text changes.
 */
public final class T3x0Typeface {

    /** The system's own default, kept for code asking "did this font fail to load?". */
    private static final Typeface SYSTEM_DEFAULT = Typeface.DEFAULT;

    private T3x0Typeface() {}

    public static void install(Context context) {
        Typeface face;
        try {
            face = ResourcesCompat.getFont(context, R.font.t3x0);
        } catch (RuntimeException e) {
            return;
        }
        if (face == null) return;
        for (String name : new String[] {"DEFAULT", "DEFAULT_BOLD", "SANS_SERIF"}) {
            try {
                Field field = Typeface.class.getDeclaredField(name);
                field.setAccessible(true);
                field.set(null, face);
            } catch (Throwable ignored) {
                // Refused: the view keeps the system face.
            }
        }
    }

    /** Whether {@code face} is Android's fallback, which a font file that failed to load gives. */
    public static boolean isSystemDefault(@Nullable Typeface face) {
        return SYSTEM_DEFAULT.equals(face) || Typeface.DEFAULT.equals(face);
    }
}
