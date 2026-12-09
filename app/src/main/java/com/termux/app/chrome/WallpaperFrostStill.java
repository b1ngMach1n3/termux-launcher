package com.termux.app.chrome;

import android.content.Context;
import android.graphics.Bitmap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

/**
 * The launcher's own wallpaper, blurred once, for the system keyboard to sit on in other apps.
 * Android's window blur re-blurs the app behind on every frame it changes, so each key typed
 * into that app cost a full blur; a still of the same picture costs nothing per key.
 */
public final class WallpaperFrostStill {

    private WallpaperFrostStill() {}

    /**
     * Decodes the managed picture to cover {@code width}x{@code height} and blurs it by
     * {@code radiusDp}, as the launcher's glass does. Null when there is no such picture.
     */
    @Nullable
    @WorkerThread
    public static Bitmap blurred(@NonNull Context context, int width, int height, int radiusDp) {
        Bitmap source = ManagedWallpaperSource.decodeCover(
            WallpaperPictureReader.managedWallpaperExactFile(context), width, height);
        if (source == null) return null;
        Bitmap out = WallpaperBlurRenderer.preBlur(context, source, radiusDp);
        if (out != null && out != source) source.recycle();
        return out;
    }
}
