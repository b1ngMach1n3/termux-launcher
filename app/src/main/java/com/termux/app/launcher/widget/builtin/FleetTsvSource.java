package com.termux.app.launcher.widget.builtin;

import android.os.FileObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

/**
 * The fleet file in Termux's home, read on the widgets' background thread and read again when
 * it is rewritten (the server writes it whole, in place or by a rename). Also reads which host
 * this phone is ({@code ~/.config/bingtex/device}), so the dashboard can measure it itself.
 */
final class FleetTsvSource {
    interface Listener {
        /**
         * The file as read: its hosts, its last change (0 when it is missing) and this phone's
         * host name, null when the phone does not say.
         */
        void onFleet(@NonNull List<FleetTsv.Host> hosts, long modifiedMs, @Nullable String localHost);
    }

    static final String DIR = TermuxConstants.TERMUX_HOME_DIR_PATH + "/.cache";
    static final String NAME = "b1ng-fleet.tsv";
    private static final String DEVICE_FILE =
        TermuxConstants.TERMUX_HOME_DIR_PATH + "/.config/bingtex/device";
    /** Five lines of a few hundred bytes each; anything this large is not the fleet file. */
    private static final long READ_LIMIT = 256 * 1024L;
    private static final long DEBOUNCE_MS = 300L;
    private static final int WATCH_MASK = FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO;

    @NonNull private final BuiltinWidgetServices services;
    @NonNull private final Listener listener;
    @Nullable private FileObserver observer;
    /** Raised on every start and stop, so a read that lands after a stop is dropped. */
    private int generation;
    private boolean active;
    private final Runnable reload = this::reload;

    FleetTsvSource(@NonNull BuiltinWidgetServices services, @NonNull Listener listener) {
        this.services = services;
        this.listener = listener;
    }

    void start() {
        if (active) return;
        active = true;
        generation++;
        reload();
    }

    void stop() {
        if (!active) return;
        active = false;
        generation++;
        services.main().removeCallbacks(reload);
        if (observer != null) {
            observer.stopWatching();
            observer = null;
        }
    }

    /** Reads the file now, off the main thread; the answer comes back on it. */
    void reload() {
        final int asked = generation;
        try {
            services.io().execute(() -> {
                File dir = new File(DIR);
                // The folder is watched, so it has to exist before the first push lands in it.
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File file = new File(dir, NAME);
                long modified = file.isFile() ? file.lastModified() : 0L;
                List<FleetTsv.Host> hosts = FleetTsv.parse(read(file));
                String device = read(new File(DEVICE_FILE));
                String local = device == null || device.trim().isEmpty() ? null : device.trim();
                services.main().post(() -> {
                    if (!active || asked != generation) return;
                    watch();
                    listener.onFleet(hosts, modified, local);
                });
            });
        } catch (RejectedExecutionException ignored) {
            // The page is going away; nothing is shown any more.
        }
    }

    @SuppressWarnings("deprecation")
    private void watch() {
        if (observer != null) return;
        observer = new FileObserver(DIR, WATCH_MASK) {
            @Override public void onEvent(int event, @Nullable String name) {
                if ((event & WATCH_MASK) == 0 || !NAME.equals(name)) return;
                services.main().post(() -> {
                    if (!active) return;
                    services.main().removeCallbacks(reload);
                    services.main().postDelayed(reload, DEBOUNCE_MS);
                });
            }
        };
        observer.startWatching();
    }

    @Nullable private static String read(@NonNull File file) {
        try {
            if (!file.isFile() || file.length() > READ_LIMIT) return null;
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
