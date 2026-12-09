package com.termux.app.ime;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * What the Android keyboard's glass shows in other apps: the launcher's wallpaper blurred once
 * (fast), the app itself through the tint with no blur (fast), or the app blurred live by
 * Android's window blur (true frosted glass, but every key re-blurs the app behind).
 */
public final class ImeGlassMode {

    public static final String KEY = "keyboard_glass_other_apps";
    public static final String WALLPAPER = "wallpaper";
    public static final String SEE_THROUGH = "see_through";
    public static final String LIVE_BLUR = "live_blur";

    private ImeGlassMode() {}

    private static SharedPreferences store(Context context) {
        return context.getApplicationContext().getSharedPreferences("launcher_ime", Context.MODE_PRIVATE);
    }

    public static String get(Context context) {
        String v = store(context).getString(KEY, WALLPAPER);
        return SEE_THROUGH.equals(v) || LIVE_BLUR.equals(v) ? v : WALLPAPER;
    }

    public static void set(Context context, String value) {
        store(context).edit().putString(KEY, value == null ? WALLPAPER : value).apply();
    }
}
