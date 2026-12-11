package com.termux.app.launcher.widget.builtin;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.StatFs;
import android.text.format.DateFormat;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.app.notice.AppNotice;
import com.termux.app.notice.AppNoticeItem;
import com.termux.app.statusbar.WeatherController;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;

/**
 * B1NG FLEET on one page: the clock, the weather, the server and every device from the fleet
 * file the server pushes ({@link FleetTsvSource}), and two buttons that open Claude and the
 * B1NG menu in a Terminal window. When the file goes quiet for two minutes the server is taken
 * for down: a banner says how old the data is and this phone measures itself, so its own card
 * stays live. Drawn by {@link DashboardBoardView}; never takes the keyboard.
 */
public class DashboardWidgetView extends BuiltinWidgetView {
    /** Older than this, the server is taken for down (the terminal dashboard's own threshold). */
    static final long STALE_MS = 2 * 60 * 1000L;
    /** This phone's name on its own card when it does not say which host it is. */
    static final String PHONE_HOST = "ph0ne";
    /** One reading a minute: the last 80, as long as the server keeps. */
    private static final int LOCAL_HISTORY = 80;

    static final String CLAUDE_TITLE = "CLAUD3";
    static final String MENU_TITLE = "B1NGMENU";
    static final List<String> CLAUDE_COMMAND = Collections.singletonList("cld");
    /** The menu, then a login shell in the same window once it ends. */
    static final List<String> MENU_COMMAND = Arrays.asList("bash", "-c",
        "bash \"$HOME/.config/bingtex/b1ng\" menu; exec bash -l");

    /** The picker's card: a fleet with one device offline. */
    private static final String SAMPLE =
        "b1ngserver 1 68 73 680000000 974000000 5400000 7900000 41 126000 0 60,62,65,64,66,68 - - 40,41,43,41 72,72,73\n"
        + "b1ngmach1n3 1 35 39 1 1 1 1 37 1 0 30,32,35 100 F - -\n"
        + "b1ngt3x 1 62 58 1 1 1 1 33 1 0 58,60,62 79 D - -\n"
        + "b1ngn1x 1 77 60 1 1 1 1 36 1 0 70,74,77 60 D - -\n"
        + "b1ng0n3 0 - - - - - - - - - 47,48,47 - - - -\n";

    private final BuiltinWidgetServices.TickListener tickListener = this::onTick;
    private final WeatherController.Listener weatherListener = this::onWeather;
    @Nullable private DashboardBoardView board;
    @Nullable private FleetTsvSource source;
    @Nullable private WeatherController controller;
    @Nullable private WeatherController.Weather weather;
    @Nullable private String weatherError;

    @NonNull private List<FleetTsv.Host> fileHosts = Collections.emptyList();
    private long fileModifiedMs;
    @Nullable private String localHost;
    @Nullable private FleetTsv.Host localStats;
    private long localMeasuredMs;
    private boolean measuring;
    private final List<Integer> localRam = new ArrayList<>();

    public DashboardWidgetView(@NonNull Context context, @NonNull BuiltinWidgetServices services,
                               @NonNull BuiltinWidgetStyle style) {
        super(context, BuiltinWidgetKind.DASHBOARD, services, style);
    }

    /** The board fills any size itself; it is never zoomed nor rebuilt for a size bucket. */
    @Override protected boolean zoomsToFill(@NonNull BuiltinWidgetSpan span) { return false; }
    @Override protected boolean rebuildsForSpan() { return false; }

    @Override protected void onBuild(@NonNull FrameLayout frame, @NonNull BuiltinWidgetSpan span,
                                     @NonNull BuiltinWidgetUi ui) {
        board = new DashboardBoardView(getContext(), style(), this::onButton);
        board.setPreview(isPreview());
        frame.addView(board, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT));
        if (isPreview()) fileHosts = FleetTsv.parse(SAMPLE);
        present();
    }

    // ----- lifecycle ------------------------------------------------------------------------

    @Override protected void onStart() {
        services.addTickListener(tickListener);
        source = new FleetTsvSource(services, this::onFleet);
        source.start();
        controller = services.acquireWeather(weatherListener);
        if (weather == null && controller.cache().valid) onWeather(controller.cache());
        present();
    }

    @Override protected void onStop() {
        services.removeTickListener(tickListener);
        if (source != null) source.stop();
        source = null;
        services.releaseWeather(weatherListener);
        controller = null;
    }

    /** A tap on the board (not a button) reads the fleet and the weather again. */
    @Override protected void onTap() {
        if (isPreview()) return;
        if (source != null) source.reload();
        WeatherController current = controller;
        if (current != null) current.forceRefresh();
    }

    private void onTick() {
        present();
    }

    private void onFleet(@NonNull List<FleetTsv.Host> hosts, long modifiedMs,
                         @Nullable String local) {
        fileHosts = hosts;
        fileModifiedMs = modifiedMs;
        localHost = local;
        present();
    }

    private void onWeather(@NonNull WeatherController.Weather value) {
        if (!isStarted()) return;
        if (value.valid) {
            weather = value;
            weatherError = null;
        } else if (weather == null || "unknown-place".equals(value.error)) {
            // A failed refresh keeps the forecast already shown, as the Weather widget does.
            weather = null;
            weatherError = value.error;
        }
        present();
    }

    // ----- what the board shows -------------------------------------------------------------

    /** Hands the board the time, the fleet (with this phone's own card while stale) and weather. */
    private void present() {
        DashboardBoardView view = board;
        if (view == null) return;
        long nowMs = System.currentTimeMillis();
        Date now = new Date(nowMs);
        String pattern = DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm";
        view.setTime(new SimpleDateFormat(pattern, Locale.getDefault()).format(now), nowMs / 1000L);

        boolean stale = !isPreview() && (fileModifiedMs <= 0L || nowMs - fileModifiedMs > STALE_MS);
        List<FleetTsv.Host> hosts = new ArrayList<>();
        String self = localHost != null ? localHost : PHONE_HOST;
        boolean placed = false;
        for (FleetTsv.Host host : fileHosts) {
            if (stale && FleetTsv.SERVER.equals(host.host)) {
                hosts.add(host.offline());
            } else if (stale && localStats != null && host.host.equals(self)) {
                hosts.add(localStats);
                placed = true;
            } else {
                hosts.add(host);
            }
        }
        if (stale && localStats != null && !placed) hosts.add(localStats);
        if (stale && !isPreview() && !measuring && nowMs - localMeasuredMs > 50_000L) measureLocal(self);

        String banner = null;
        if (stale) {
            String server = FleetTsv.aliasOf(FleetTsv.SERVER);
            banner = fileModifiedMs <= 0L
                ? getContext().getString(R.string.bw_dashboard_server_down_no_data, server)
                : getContext().getString(R.string.bw_dashboard_server_down,
                    server, FleetTsv.duration((nowMs - fileModifiedMs) / 1000L));
        }
        int online = 0;
        for (FleetTsv.Host host : hosts) if (host.online) online++;
        int total = hosts.isEmpty() ? FleetTsv.ORDER.size() : hosts.size();
        String day = new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now);
        String subtitle = getContext().getString(R.string.bw_dashboard_subtitle, online, total, day);
        view.setFleet(FleetTsv.ordered(hosts), banner, subtitle, nowMs / 1000L);

        TermuxAppSharedPreferences preferences = preferences();
        boolean fahrenheit = preferences != null && preferences.isStatusWidgetWeatherFahrenheit();
        String empty = getContext().getString("no-location".equals(weatherError)
            ? R.string.bw_feeds_weather_no_location : R.string.bw_feeds_weather_empty);
        view.setWeather(weather, fahrenheit, empty);
    }

    /**
     * This phone's own reading, made on the widgets' thread: memory from the activity manager,
     * the data partition's space and the battery's sticky broadcast, temperature included.
     */
    private void measureLocal(@NonNull String host) {
        measuring = true;
        Context context = getContext().getApplicationContext();
        try {
            services.io().execute(() -> {
                FleetTsv.Host reading = readLocal(context, host);
                services.main().post(() -> {
                    measuring = false;
                    localMeasuredMs = System.currentTimeMillis();
                    if (reading == null) return;
                    localRam.add(reading.ramPct);
                    while (localRam.size() > LOCAL_HISTORY) localRam.remove(0);
                    int[] history = new int[localRam.size()];
                    for (int i = 0; i < history.length; i++) history[i] = localRam.get(i);
                    localStats = new FleetTsv.Host(reading.host, true, reading.ramPct,
                        reading.diskPct, reading.diskUsedKb, reading.diskTotalKb,
                        reading.memUsedKb, reading.memTotalKb, reading.tempC, reading.uptimeSec,
                        reading.lastSeenSec, history, reading.batteryPct, reading.batteryState,
                        new int[0], new int[0]);
                    if (isStarted()) present();
                });
            });
        } catch (RejectedExecutionException e) {
            measuring = false;
        }
    }

    @Nullable private static FleetTsv.Host readLocal(@NonNull Context context, @NonNull String host) {
        try {
            long memTotal = -1, memUsed = -1;
            int ramPct = -1;
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                if (info.totalMem > 0) {
                    memTotal = info.totalMem / 1024L;
                    memUsed = (info.totalMem - info.availMem) / 1024L;
                    ramPct = (int) (memUsed * 100L / memTotal);
                }
            }
            long diskTotal = -1, diskUsed = -1;
            int diskPct = -1;
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            if (fs.getTotalBytes() > 0) {
                diskTotal = fs.getTotalBytes() / 1024L;
                diskUsed = (fs.getTotalBytes() - fs.getAvailableBytes()) / 1024L;
                diskPct = (int) (diskUsed * 100L / diskTotal);
            }
            int battery = -1, temp = -1;
            char state = '-';
            Intent sticky = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) battery = level * 100 / scale;
                int tenths = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (tenths != Integer.MIN_VALUE && tenths > 0) temp = Math.round(tenths / 10f);
                int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                state = status == BatteryManager.BATTERY_STATUS_CHARGING ? 'C'
                    : status == BatteryManager.BATTERY_STATUS_FULL ? 'F' : 'D';
            }
            long uptime = android.os.SystemClock.elapsedRealtime() / 1000L;
            return new FleetTsv.Host(host, true, ramPct, diskPct, diskUsed, diskTotal, memUsed,
                memTotal, temp, uptime, System.currentTimeMillis() / 1000L, new int[0], battery,
                state, new int[0], new int[0]);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ----- the buttons ----------------------------------------------------------------------

    /**
     * Opens the button's Terminal window through the host's login shell, the same path the
     * local API's window.open takes, or brings it up when one by that title is already open.
     */
    private void onButton(int which) {
        if (isPreview()) return;
        boolean claude = which == DashboardBoardView.BUTTON_CLAUDE;
        String title = claude ? CLAUDE_TITLE : MENU_TITLE;
        boolean opened;
        try {
            BuiltinWidgetServices.Host host = services.host();
            opened = host.focusCommandWindow(title)
                || host.openCommandWindow(claude ? CLAUDE_COMMAND : MENU_COMMAND, title);
        } catch (RuntimeException e) {
            opened = false;
        }
        if (!opened) {
            AppNotice.show(getContext(), AppNoticeItem.Kind.ERROR, R.drawable.ic_ms_terminal,
                getContext().getString(R.string.bw_dashboard_window_unavailable), null, false);
        }
    }
}
