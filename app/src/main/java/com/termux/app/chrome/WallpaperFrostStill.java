package com.termux.app.chrome;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

/**
 * The wallpaper on screen, blurred once, for the system keyboard to sit on in other apps.
 * Android's window blur re-blurs the app behind on every frame it changes, so each key typed
 * into that app cost a full blur; a still of the same picture costs nothing per key.
 */
public final class WallpaperFrostStill {

    private WallpaperFrostStill() {}

    /**
     * The launcher's own picture when it is the one on screen, else the phone's still wallpaper
     * (as the launcher's editor reads it), covering {@code width}x{@code height} and blurred by
     * {@code radiusDp}. Null under a live wallpaper or when the phone's picture cannot be read.
     */
    @Nullable
    @WorkerThread
    public static Bitmap blurred(@NonNull Context context,
                                 @Nullable TermuxAppSharedPreferences preferences,
                                 int width, int height, int radiusDp) {
        Bitmap source = WallpaperPictureReader.managedPictureOnScreen(context, preferences)
            ? ManagedWallpaperSource.decodeCover(
                WallpaperPictureReader.managedWallpaperExactFile(context), width, height)
            : systemStill(context, width, height);
        if (source == null) return null;
        Bitmap out = WallpaperBlurRenderer.preBlur(context, source, radiusDp);
        if (out != null && out != source) source.recycle();
        return out;
    }

    /** What identifies the picture {@link #blurred} reads, so a new one is read again. */
    @NonNull
    public static String identity(@NonNull Context context,
                                  @Nullable TermuxAppSharedPreferences preferences) {
        if (WallpaperPictureReader.managedPictureOnScreen(context, preferences))
            return "managed:" + WallpaperPictureReader.managedWallpaperExactFile(context).lastModified();
        try {
            return "system:" + WallpaperManager.getInstance(context).getWallpaperId(WallpaperManager.FLAG_SYSTEM);
        } catch (RuntimeException e) {
            return "none";
        }
    }

    @Nullable
    private static Bitmap systemStill(@NonNull Context context, int width, int height) {
        try {
            WallpaperManager manager = WallpaperManager.getInstance(context);
            // A live wallpaper has no still to stand in for it.
            if (manager.getWallpaperInfo() != null) return null;
            Drawable picture = manager.getDrawable();
            if (picture == null) return null;
            int w = picture.getIntrinsicWidth(), h = picture.getIntrinsicHeight();
            if (w <= 0 || h <= 0) return null;
            // Drawn straight at a size that covers the screen, never bigger than the picture.
            float scale = Math.min(1f, Math.max(width / (float) w, height / (float) h));
            Bitmap out = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), Bitmap.Config.ARGB_8888);
            picture.setBounds(0, 0, out.getWidth(), out.getHeight());
            picture.draw(new Canvas(out));
            // A stale cached copy is what made the lock screen's picture flash on later reads.
            manager.forgetLoadedWallpaper();
            return out;
        } catch (RuntimeException e) {
            // No permission to read the phone's wallpaper: the keyboard wears its plain tint.
            return null;
        }
    }
}
