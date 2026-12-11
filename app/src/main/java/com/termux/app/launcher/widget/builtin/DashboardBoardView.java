package com.termux.app.launcher.widget.builtin;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.termux.R;
import com.termux.app.material.M3;
import com.termux.app.statusbar.WeatherController;
import com.termux.app.statusbar.WeatherIconDrawable;
import com.termux.app.statusbar.WeatherIcons;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Dashboard drawn on one canvas, top to bottom: the clock, the fleet line, the weather, the
 * server's card with its graphs, one row per device and the two buttons. Laid out in dp at the
 * view's width; a view too short for the whole board draws it scaled down, so nothing clips.
 * Animations run only on a change (the clock's digits roll, the fleet line types itself, numbers
 * count to their new value) and the offline pulse only while a host is offline; all of them stop
 * while the view is not shown.
 */
final class DashboardBoardView extends View {
    interface Listener { void onButton(int which); }

    static final int BUTTON_CLAUDE = 0;
    static final int BUTTON_MENU = 1;

    // ----- the design, in dp ----------------------------------------------------------------
    private static final float PAD = 16f;
    private static final float GAP = 12f;
    private static final float SUB_H = 20f;
    private static final float BANNER_H = 26f;
    private static final float WX_NOW_H = 58f;
    private static final float WX_ROW_H = 50f;
    private static final float WX_EMPTY_H = 20f;
    private static final float CARD_PAD = 12f;
    private static final float CARD_TITLE_H = 34f;
    private static final float METRIC_MIN = 50f;
    private static final float METRIC_MAX = 96f;
    private static final float METRIC_GAP = 6f;
    private static final float LABEL_W = 96f;
    private static final float DEV_H = 50f;
    private static final float BTN_H = 44f;
    private static final float BTN_MAX_W = 220f;
    private static final float CLOCK_MIN = 40f;
    private static final float CLOCK_MAX = 132f;
    private static final float HOUR_COLUMN_W = 46f;
    /** Hours apart in the weather's hour strip, as the terminal dashboard showed them. */
    private static final int HOUR_STEP = 3;
    private static final int MAX_COLUMNS = 8;

    private static final long ROLL_MS = 520L;
    private static final long COUNT_MS = 800L;
    private static final long TYPE_MS_PER_CHAR = 22L;
    /** The offline pulse: ten steps there and back, as the terminal drew it, at eight a second. */
    private static final long PULSE_STEP_MS = 125L;
    private static final int PULSE_STEPS = 10;

    private static final String ICON_TEMP = "";
    private static final String ICON_RAM = glyph(0xF035B);
    private static final String ICON_DISK = glyph(0xF02CA);
    private static final String ICON_UP = glyph(0xF051F);
    private static final String ICON_CHARGING = glyph(0xF0084);
    private static final String ICON_FULL = glyph(0xF0085);
    private static final String ICON_CLAUDE = glyph(0xF06A9);
    private static final String ICON_MENU = glyph(0xF035C);
    private static final int[] ICON_BATTERY = {0xF008E, 0xF007A, 0xF007B, 0xF007C, 0xF007D,
        0xF007E, 0xF007F, 0xF0080, 0xF0081, 0xF0082, 0xF0079};

    @NonNull private final BuiltinWidgetStyle style;
    @NonNull private final Listener listener;
    @NonNull private final Typeface pixel;
    @Nullable private final Typeface nerd;
    @ColorInt private final int ink, dim, faint, primary, tertiary, onPrimary, onTertiary;
    @ColorInt private final int green, yellow, red, panel;

    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Rect bounds = new Rect();
    private final Path path = new Path();
    private final Path area = new Path();
    private final Map<String, WeatherIconDrawable> skies = new HashMap<>();
    private final DashPathEffect dotted = new DashPathEffect(new float[] {1f, 3f}, 0f);

    // ----- what is shown ---------------------------------------------------------------------
    @NonNull private List<FleetTsv.Host> hosts = Collections.emptyList();
    @Nullable private String banner;
    @NonNull private String subtitle = "";
    @NonNull private String clock = "";
    @NonNull private String clockBefore = "";
    @Nullable private WeatherController.Weather weather;
    private boolean fahrenheit;
    @NonNull private String weatherEmpty = "";
    private boolean preview;
    private long nowSec;

    // ----- animation state --------------------------------------------------------------------
    private float roll = 1f, typed = 1f, count = 1f;
    private int pulse;
    private boolean pulsing;
    @Nullable private ValueAnimator rollAnim, typeAnim, countAnim;
    private final Map<String, float[]> countFrom = new HashMap<>();
    private final Map<String, float[]> countTo = new HashMap<>();
    private final Runnable pulseStep = new Runnable() {
        @Override public void run() {
            pulse = (pulse + 1) % (PULSE_STEPS * 2);
            invalidate();
            if (pulsing) postDelayed(this, PULSE_STEP_MS);
        }
    };

    // ----- layout, in dp, made when the size or the data changes -----------------------------
    private boolean dirty = true;
    private float scale = 1f;
    private float w, h, clockTop, clockH, clockSize, subY, bannerY, wxY, wxH, cardY, cardH;
    private float metricH, devY, btnY, gap;
    private final RectF[] buttons = {new RectF(), new RectF()};
    private int pressed = -1;

    DashboardBoardView(@NonNull Context context, @NonNull BuiltinWidgetStyle style,
                       @NonNull Listener listener) {
        super(context);
        this.style = style;
        this.listener = listener;
        pixel = pixelFace(context);
        nerd = style.nerd;
        ink = style.onSurface;
        dim = style.onSurfaceVariant;
        faint = style.outlineVariant;
        primary = style.primary;
        onPrimary = style.onPrimary;
        // The roles the terminal's TERMUX_MATERIAL_TERTIARY exports, so the board matches the shell.
        tertiary = M3.color(context, com.google.android.material.R.attr.colorTertiary,
            R.color.termux_primary);
        onTertiary = M3.color(context, com.google.android.material.R.attr.colorOnTertiary,
            R.color.termux_on_primary);
        green = style.done;
        yellow = style.warm;
        red = style.error;
        panel = ColorUtils.setAlphaComponent(style.containerHigh, 0x8C);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @NonNull private static Typeface pixelFace(@NonNull Context context) {
        try {
            Typeface face = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.t3x0);
            if (face != null) return face;
        } catch (RuntimeException ignored) {
            // No font: the default face, which the launcher already points at t3x0.
        }
        return Typeface.DEFAULT;
    }

    @NonNull private static String glyph(int codePoint) {
        return new String(Character.toChars(codePoint));
    }

    // ----- input -----------------------------------------------------------------------------

    void setPreview(boolean value) { preview = value; }

    /** The fleet in drawing order, the banner (null when the data is fresh) and the fleet line. */
    void setFleet(@NonNull List<FleetTsv.Host> ordered, @Nullable String banner,
                  @NonNull String subtitle, long nowSec) {
        this.nowSec = nowSec;
        boolean animate = canAnimate();
        // Every number starts from what is on screen now and counts to its new value.
        Map<String, float[]> shown = new HashMap<>();
        for (FleetTsv.Host host : hosts) shown.put(host.host, values(host.host));
        countFrom.clear();
        countTo.clear();
        boolean changed = false;
        for (FleetTsv.Host host : ordered) {
            float[] to = {host.ramPct, host.diskPct, host.tempC, host.batteryPct};
            float[] from = shown.get(host.host);
            // A host seen for the first time counts up from nothing.
            if (from == null && animate) from = new float[] {0f, 0f, 0f, 0f};
            countTo.put(host.host, to);
            if (from != null) {
                countFrom.put(host.host, from);
                for (int i = 0; i < to.length; i++) changed |= from[i] != to[i];
            }
        }
        hosts = ordered;
        this.banner = banner;
        if (changed && animate) start(countAnim = restart(countAnim, COUNT_MS, v -> count = v));
        else count = 1f;
        setSubtitle(subtitle, animate);
        syncPulse();
        // The rows and the banner decide the layout; it is made again at the next draw.
        dirty = true;
        setContentDescription(subtitle + (banner == null ? "" : ". " + banner));
        invalidate();
    }

    void setTime(@NonNull String clock, long nowSec) {
        this.nowSec = nowSec;
        if (clock.equals(this.clock)) return;
        clockBefore = this.clock;
        this.clock = clock;
        if (canAnimate() && !clockBefore.isEmpty() && clockBefore.length() == clock.length()) {
            start(rollAnim = restart(rollAnim, ROLL_MS, v -> roll = v));
        } else {
            roll = 1f;
        }
        invalidate();
    }

    void setWeather(@Nullable WeatherController.Weather weather, boolean fahrenheit,
                    @NonNull String empty) {
        boolean had = this.weather != null;
        this.weather = weather != null && weather.valid ? weather : null;
        this.fahrenheit = fahrenheit;
        weatherEmpty = empty;
        if (had != (this.weather != null)) dirty = true;
        invalidate();
    }

    private void setSubtitle(@NonNull String value, boolean animate) {
        if (value.equals(subtitle)) return;
        subtitle = value;
        if (animate) {
            start(typeAnim = restart(typeAnim, TYPE_MS_PER_CHAR * Math.max(1, value.length()),
                v -> typed = v));
        } else {
            typed = 1f;
        }
    }

    /** What a number shows now: between its old and new value while it counts. */
    @NonNull private float[] values(@NonNull String host) {
        float[] to = countTo.get(host);
        if (to == null) return new float[] {-1f, -1f, -1f, -1f};
        float[] from = countFrom.get(host);
        float[] out = to.clone();
        if (from == null) return out;
        for (int i = 0; i < out.length; i++) {
            if (from[i] >= 0f && to[i] >= 0f) out[i] = from[i] + (to[i] - from[i]) * count;
        }
        return out;
    }

    // ----- animation -------------------------------------------------------------------------

    private interface Progress { void set(float value); }

    @NonNull private ValueAnimator restart(@Nullable ValueAnimator old, long ms,
                                           @NonNull Progress progress) {
        if (old != null) old.cancel();
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(ms);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            progress.set((float) a.getAnimatedValue());
            invalidate();
        });
        return anim;
    }

    private static void start(@NonNull ValueAnimator anim) { anim.start(); }

    private boolean canAnimate() {
        return !preview && isAttachedToWindow() && isShown();
    }

    private boolean anyOffline() {
        for (FleetTsv.Host host : hosts) if (!host.online) return true;
        return false;
    }

    private void syncPulse() {
        boolean want = canAnimate() && anyOffline();
        if (want == pulsing) return;
        pulsing = want;
        removeCallbacks(pulseStep);
        if (want) postDelayed(pulseStep, PULSE_STEP_MS);
    }

    /** Off screen: every animation jumps to its end and the pulse stops, so nothing draws unseen. */
    private void settle() {
        if (rollAnim != null) rollAnim.end();
        if (typeAnim != null) typeAnim.end();
        if (countAnim != null) countAnim.end();
        roll = 1f;
        typed = 1f;
        count = 1f;
        pulsing = false;
        removeCallbacks(pulseStep);
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) syncPulse();
        else settle();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncPulse();
    }

    @Override protected void onDetachedFromWindow() {
        settle();
        super.onDetachedFromWindow();
    }

    // ----- touch -----------------------------------------------------------------------------

    @Override public boolean onTouchEvent(@NonNull MotionEvent event) {
        if (preview || scale <= 0f) return false;
        float x = event.getX() / scale, y = event.getY() / scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = hit(x, y);
                if (pressed < 0) return false;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pressed >= 0 && hit(x, y) != pressed) {
                    pressed = -1;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                int which = pressed;
                pressed = -1;
                invalidate();
                if (which >= 0 && hit(x, y) == which) {
                    performClick();
                    listener.onButton(which);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                invalidate();
                return true;
            default:
                return pressed >= 0;
        }
    }

    @Override public boolean performClick() {
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        return super.performClick();
    }

    private int hit(float x, float y) {
        for (int i = 0; i < buttons.length; i++) if (buttons[i].contains(x, y)) return i;
        return -1;
    }

    // ----- layout ----------------------------------------------------------------------------

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        dirty = true;
    }

    private int deviceCount() { return Math.max(0, hosts.size() - (hasServer() ? 1 : 0)); }

    private boolean hasServer() {
        return !hosts.isEmpty() && FleetTsv.SERVER.equals(hosts.get(0).host);
    }

    /** Everything but the clock and the graphs' extra room, in dp. */
    private float fixedHeight() {
        return PAD * 2 + 6f + SUB_H + (banner != null ? BANNER_H + 4f : 0f)
            + (weather != null ? WX_NOW_H + 6f + WX_ROW_H * 2 + 4f : WX_EMPTY_H) + GAP
            + CARD_TITLE_H + CARD_PAD + 3 * (METRIC_MIN + METRIC_GAP) + GAP
            + deviceCount() * DEV_H + GAP + BTN_H;
    }

    /** The clock's digit height for {@code width} dp of room, and its text size for that. */
    private float clockHeightFor(float width) {
        big.setTypeface(pixel);
        big.setTextSize(100f);
        float advance = clockAdvance("88:88");
        big.getTextBounds("0123456789", 0, 10, bounds);
        float ratio = bounds.height() / 100f;
        if (advance <= 0f || ratio <= 0f) return CLOCK_MIN;
        return width / advance * 100f * ratio;
    }

    private float clockAdvance(@NonNull String value) {
        float digit = big.measureText("8");
        float total = 0f;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            total += Character.isDigit(c) ? digit : big.measureText(String.valueOf(c));
        }
        return total;
    }

    private void plan() {
        dirty = false;
        float density = style.density;
        float width = getWidth() / density, height = getHeight() / density;
        if (width <= 0f || height <= 0f) {
            scale = density;
            w = width;
            h = height;
            return;
        }
        float fixed = fixedHeight();
        // Too short for the whole board at its design: it is drawn scaled, never clipped.
        float shrink = Math.min(1f, height / (fixed + CLOCK_MIN));
        scale = density * shrink;
        w = getWidth() / scale;
        h = getHeight() / scale;
        float inner = w - PAD * 2;
        float wanted = Math.min(CLOCK_MAX, clockHeightFor(inner * 0.92f));
        clockH = Math.max(CLOCK_MIN, Math.min(wanted, h - fixed));
        float extra = Math.max(0f, h - fixed - clockH);
        // Half the spare room goes to the server's graphs, the rest opens the gaps evenly.
        float grow = Math.min(METRIC_MAX - METRIC_MIN, extra / 2f / 3f);
        metricH = METRIC_MIN + grow;
        gap = GAP + (extra - grow * 3) / 3f;

        big.setTextSize(100f);
        big.getTextBounds("0123456789", 0, 10, bounds);
        clockSize = bounds.height() > 0 ? clockH / bounds.height() * 100f : clockH;

        float y = PAD;
        clockTop = y;
        y += clockH + 6f;
        subY = y;
        y += SUB_H;
        bannerY = y;
        if (banner != null) y += BANNER_H + 4f;
        wxY = y;
        wxH = weather != null ? WX_NOW_H + 6f + WX_ROW_H * 2 + 4f : WX_EMPTY_H;
        y += wxH + gap;
        cardY = y;
        cardH = CARD_TITLE_H + 3 * (metricH + METRIC_GAP) + CARD_PAD;
        y += cardH + gap;
        devY = y;
        y += deviceCount() * DEV_H + gap;
        btnY = h - PAD - BTN_H;
        float btnW = Math.min(BTN_MAX_W, (inner - GAP) / 2f);
        float left = (w - btnW * 2 - GAP) / 2f;
        buttons[0].set(left, btnY, left + btnW, btnY + BTN_H);
        buttons[1].set(left + btnW + GAP, btnY, left + btnW * 2 + GAP, btnY + BTN_H);
    }

    // ----- drawing ---------------------------------------------------------------------------

    @Override protected void onDraw(@NonNull Canvas canvas) {
        if (dirty) plan();
        if (w <= 0f || h <= 0f) return;
        canvas.save();
        canvas.scale(scale, scale);
        drawClock(canvas);
        drawSubtitle(canvas);
        if (banner != null) drawBanner(canvas);
        drawWeather(canvas);
        drawServer(canvas);
        drawDevices(canvas);
        drawButtons(canvas);
        canvas.restore();
    }

    /** Pixel type in the theme's two accents, top to bottom, as the terminal drew its big text. */
    private void gradient(@NonNull Paint paint, float top, float bottom) {
        paint.setShader(new LinearGradient(0f, top, 0f, bottom, primary, tertiary,
            Shader.TileMode.CLAMP));
    }

    private void drawClock(@NonNull Canvas canvas) {
        if (clock.isEmpty()) return;
        big.setTypeface(pixel);
        big.setTextSize(clockSize);
        big.getTextBounds("0123456789", 0, 10, bounds);
        float baseline = clockTop - bounds.top;
        float digit = big.measureText("8");
        float total = clockAdvance(clock);
        float x = (w - total) / 2f;
        gradient(big, clockTop, clockTop + clockH);
        canvas.save();
        canvas.clipRect(0f, clockTop - 2f, w, clockTop + clockH + 2f);
        for (int i = 0; i < clock.length(); i++) {
            char c = clock.charAt(i);
            String now = String.valueOf(c);
            float cell = Character.isDigit(c) ? digit : big.measureText(now);
            float cx = x + (cell - big.measureText(now)) / 2f;
            char was = i < clockBefore.length() ? clockBefore.charAt(i) : c;
            if (roll < 1f && was != c) {
                // The old digit rolls up and out as the new one rolls in from below.
                float shift = clockH * 1.1f;
                String old = String.valueOf(was);
                big.setAlpha(Math.round(255 * (1f - roll)));
                canvas.drawText(old, x + (cell - big.measureText(old)) / 2f,
                    baseline - shift * roll, big);
                big.setAlpha(Math.round(255 * roll));
                canvas.drawText(now, cx, baseline + shift * (1f - roll), big);
                big.setAlpha(255);
            } else {
                canvas.drawText(now, cx, baseline, big);
            }
            x += cell;
        }
        canvas.restore();
        big.setShader(null);
    }

    private void drawSubtitle(@NonNull Canvas canvas) {
        if (subtitle.isEmpty()) return;
        mono(12f, dim);
        float full = text.measureText(subtitle);
        float x = (w - full) / 2f;
        float baseline = subY + 14f;
        int shown = Math.min(subtitle.length(), Math.round(subtitle.length() * typed));
        canvas.drawText(subtitle, 0, shown, x, baseline, text);
        if (typed < 1f) {
            // The caret the line is typed behind.
            float cx = x + text.measureText(subtitle, 0, shown);
            fill.setColor(primary);
            canvas.drawRect(cx + 1f, baseline - 11f, cx + 7f, baseline + 2f, fill);
        }
    }

    private void drawBanner(@NonNull Canvas canvas) {
        String value = banner == null ? "" : banner;
        mono(12f, yellow);
        float width = text.measureText(value) + 24f;
        float left = (w - width) / 2f;
        rect.set(left, bannerY, left + width, bannerY + BANNER_H);
        fill.setColor(ColorUtils.setAlphaComponent(yellow, 0x2E));
        canvas.drawRoundRect(rect, BANNER_H / 2f, BANNER_H / 2f, fill);
        canvas.drawText(value, left + 12f, bannerY + 17.5f, text);
    }

    // ----- weather ---------------------------------------------------------------------------

    private void drawWeather(@NonNull Canvas canvas) {
        float left = PAD, right = w - PAD;
        WeatherController.Weather wx = weather;
        if (wx == null) {
            mono(12f, dim);
            canvas.drawText(weatherEmpty, (w - text.measureText(weatherEmpty)) / 2f, wxY + 14f, text);
            return;
        }
        // Now: the temperature in pixel type, the sky, then the condition over a small grid.
        float top = wxY;
        big.setTypeface(pixel);
        big.setShader(null);
        big.setColor(ink);
        String temp = WeatherController.formatTempBare(wx.currentC, fahrenheit);
        big.setTextSize(100f);
        big.getTextBounds("0123456789", 0, 10, bounds);
        big.setTextSize(40f / Math.max(1, bounds.height()) * 100f);
        big.getTextBounds("0123456789", 0, 10, bounds);
        gradient(big, top + 4f, top + 44f);
        canvas.drawText(temp, left, top + 4f - bounds.top, big);
        float x = left + big.measureText(temp) + 3f;
        big.setShader(null);
        mono(13f, primary);
        canvas.drawText(fahrenheit ? "°F" : "°C", x, top + 16f, text);
        x += text.measureText("°C") + 8f;
        sky(canvas, wx.currentCode, wx.currentIsDay, x, top + 6f, 40f);
        x += 48f;

        float gridLeft = x, gridW = right - x;
        String place = WeatherWidgetModel.shortPlace(wx.locationName).toUpperCase(Locale.getDefault());
        mono(11f, dim);
        float placeW = place.isEmpty() ? 0f : text.measureText(place);
        if (!place.isEmpty()) canvas.drawText(place, right - placeW, top + 15f, text);
        String condition = WeatherController.describe(wx.currentCode);
        if ("—".equals(condition)) condition = "";
        mono(13f, ink);
        canvas.drawText(ellipsize(condition, gridW - placeW - 8f), gridLeft, top + 15f, text);

        String high = "", low = "";
        if (!wx.daily.isEmpty()) {
            high = WeatherController.formatTemp(wx.daily.get(0).maxC, fahrenheit);
            low = WeatherController.formatTemp(wx.daily.get(0).minC, fahrenheit);
        }
        String[][] cells = {
            {"FEELS", WeatherController.formatTemp(wx.feelsLikeC, fahrenheit)},
            {"HI/LO", high.isEmpty() ? "-" : high + "/" + low},
            {"HUM", Double.isNaN(wx.humidityPct) ? "-" : Math.round(wx.humidityPct) + "%"},
            {"WIND", Double.isNaN(wx.windKmh) ? "-" : Math.round(wx.windKmh) + "km/h"},
            {"UV", Double.isNaN(wx.uvIndexMax) ? "-" : String.valueOf(Math.round(wx.uvIndexMax))},
            {"SUN", wx.sunrise.isEmpty() ? "-" : wx.sunrise + "-" + wx.sunset},
        };
        float cellW = gridW / 3f;
        for (int i = 0; i < cells.length; i++) {
            float cx = gridLeft + (i % 3) * cellW;
            float baseline = top + 34f + (i / 3) * 18f;
            mono(10f, dim);
            canvas.drawText(cells[i][0], cx, baseline, text);
            float lw = text.measureText(cells[i][0]) + 4f;
            mono(11.5f, i == 4 || i == 5 ? yellow : ink);
            canvas.drawText(ellipsize(cells[i][1], cellW - lw - 4f), cx + lw, baseline, text);
        }

        // The next hours, three apart, and the coming days, each in aligned columns.
        float rowY = top + WX_NOW_H + 6f;
        int columns = Math.max(4, Math.min(MAX_COLUMNS, (int) ((right - left) / HOUR_COLUMN_W)));
        float colW = (right - left) / columns;
        List<String> isos = new ArrayList<>(wx.hourly.size());
        for (WeatherController.Hourly hour : wx.hourly) isos.add(hour.iso);
        int first = WeatherWidgetModel.firstUpcoming(isos,
            WeatherWidgetModel.currentHourIso(Calendar.getInstance()));
        for (int c = 0; c < columns && first >= 0; c++) {
            int i = first + c * HOUR_STEP;
            if (i >= wx.hourly.size()) break;
            WeatherController.Hourly hour = wx.hourly.get(i);
            column(canvas, left + c * colW, colW, rowY,
                WeatherWidgetModel.hourLabel(hour.iso) + "h", false, hour.code, hour.isDay,
                WeatherController.formatTemp(hour.tempC, fahrenheit));
        }
        rowY += WX_ROW_H + 4f;
        for (int c = 0; c < columns && c < wx.daily.size(); c++) {
            WeatherController.Daily day = wx.daily.get(c);
            column(canvas, left + c * colW, colW, rowY, WeatherWidgetModel.weekday(day.date),
                c == 0, day.code, true, WeatherController.formatTempBare(day.maxC, fahrenheit)
                    + "/" + WeatherController.formatTemp(day.minC, fahrenheit));
        }
    }

    private void column(@NonNull Canvas canvas, float left, float width, float top,
                        @NonNull String label, boolean today, int code, boolean isDay,
                        @NonNull String value) {
        float cx = left + width / 2f;
        mono(10.5f, today ? primary : dim);
        canvas.drawText(label, cx - text.measureText(label) / 2f, top + 11f, text);
        sky(canvas, code, isDay, cx - 11f, top + 14f, 22f);
        mono(11f, ink);
        String shown = ellipsize(value, width - 2f);
        canvas.drawText(shown, cx - text.measureText(shown) / 2f, top + 47f, text);
    }

    /** The weather widget's own pictures, in its tints: the sun warm, the moon and rain primary. */
    private void sky(@NonNull Canvas canvas, int code, boolean isDay, float left, float top,
                     float side) {
        WeatherIcons.Icon icon = WeatherIcons.forCode(code, isDay);
        boolean sun = WeatherWidgetModel.tone(code, isDay) == WeatherWidgetModel.Tone.SUN;
        int accent = sun ? yellow : primary;
        String key = icon.key + accent;
        WeatherIconDrawable drawable = skies.get(key);
        if (drawable == null) {
            drawable = new WeatherIconDrawable(getContext());
            drawable.set(icon, dim, accent);
            skies.put(key, drawable);
        }
        drawable.setBounds(Math.round(left), Math.round(top), Math.round(left + side),
            Math.round(top + side));
        drawable.draw(canvas);
    }

    // ----- the server --------------------------------------------------------------------------

    private void drawServer(@NonNull Canvas canvas) {
        FleetTsv.Host server = hasServer() ? hosts.get(0) : null;
        float left = PAD, right = w - PAD;
        rect.set(left, cardY, right, cardY + cardH);
        fill.setColor(panel);
        canvas.drawRoundRect(rect, 18f, 18f, fill);

        float x = left + CARD_PAD;
        float nameW = bigName(canvas, FleetTsv.aliasOf(FleetTsv.SERVER), x, cardY + 8f, 22f,
            server != null && server.online);
        float sx = x + nameW + 14f;
        float baseline = cardY + 25f;
        boolean online = server != null && server.online;
        dot(canvas, sx + 4f, baseline - 4f, online ? green : pulseColor());
        mono(12f, online ? ink : pulseColor());
        String status = online ? "online" : offlineText(server);
        canvas.drawText(status, sx + 14f, baseline, text);
        if (online && server.uptimeSec >= 0) {
            float ux = sx + 14f + text.measureText(status) + 14f;
            mono(12f, dim);
            String up = "up " + FleetTsv.duration(server.uptimeSec);
            if (nerd != null) {
                icon(canvas, ICON_UP, ux, baseline, 12f, dim);
                ux += 16f;
            }
            canvas.drawText(up, ux, baseline, text);
        }

        float[] now = server == null ? new float[] {-1f, -1f, -1f, -1f} : values(server.host);
        float y = cardY + CARD_TITLE_H;
        for (int k = 0; k < 3; k++) {
            int[] hist;
            String label, value, detail;
            int color;
            if (k == 0) {
                label = "TEMP";
                hist = server == null ? new int[0] : server.tempHist;
                value = now[2] < 0 ? "-" : Math.round(now[2]) + "°C";
                int max = -1, min = Integer.MAX_VALUE;
                for (int v : hist) if (v >= 0) { max = Math.max(max, v); min = Math.min(min, v); }
                detail = max < 0 ? "" : "↑" + max + " ↓" + min;
                color = tempColor(now[2]);
            } else {
                boolean ram = k == 1;
                label = ram ? "RAM" : "DISK";
                hist = server == null ? new int[0] : ram ? server.ramHist : server.diskHist;
                float pct = ram ? now[0] : now[1];
                value = pct < 0 ? "-" : Math.round(pct) + "%";
                detail = server == null ? "" : ram
                    ? FleetTsv.gib(server.memUsedKb).replace("G", "") + "/" + FleetTsv.gib(server.memTotalKb)
                    : FleetTsv.gib(server.diskUsedKb).replace("G", "") + "/" + FleetTsv.gib(server.diskTotalKb);
                if (detail.startsWith("-")) detail = "";
                color = level(pct);
            }
            if (!online) color = dim;
            float top = y + k * (metricH + METRIC_GAP);
            float lx = x;
            if (nerd != null) {
                icon(canvas, k == 0 ? ICON_TEMP : k == 1 ? ICON_RAM : ICON_DISK, lx, top + 13f, 12f, dim);
                lx += 17f;
            }
            mono(11f, dim);
            canvas.drawText(label, lx, top + 13f, text);
            mono(18f, color);
            text.setFakeBoldText(true);
            canvas.drawText(value, x, top + 34f, text);
            text.setFakeBoldText(false);
            mono(11f, dim);
            canvas.drawText(ellipsize(detail, LABEL_W - 6f), x, top + 48f, text);
            graph(canvas, hist, x + LABEL_W, top + 4f, right - CARD_PAD, top + metricH - 2f,
                color, k != 0);
        }
    }

    // ----- the devices -----------------------------------------------------------------------

    private void drawDevices(@NonNull Canvas canvas) {
        float left = PAD, right = w - PAD;
        // One name column for every row, as wide as the widest name.
        float nameW = 0f;
        big.setTypeface(pixel);
        for (FleetTsv.Host host : hosts) {
            if (FleetTsv.SERVER.equals(host.host)) continue;
            nameW = Math.max(nameW, nameWidth(host.alias(), 20f));
        }
        float y = devY;
        for (FleetTsv.Host host : hosts) {
            if (FleetTsv.SERVER.equals(host.host)) continue;
            bigName(canvas, host.alias(), left, y + 2f, 20f, host.online);
            int lineColor = host.online ? primary : faint;
            graph(canvas, host.ramHist, left + nameW + 12f, y + 4f, right, y + 22f, lineColor, true);
            float baseline = y + 40f;
            if (!host.online) {
                int pulseInk = pulseColor();
                dot(canvas, left + 4f, baseline - 4f, pulseInk);
                mono(12f, pulseInk);
                canvas.drawText(offlineText(host), left + 14f, baseline, text);
            } else {
                status(canvas, host, left, right, baseline);
            }
            y += DEV_H;
        }
    }

    /** ● 37°C  ▮100%  RAM ▬▬▭ 35%  DISK ▬▬▭ 39%, in fixed columns so the rows line up. */
    private void status(@NonNull Canvas canvas, @NonNull FleetTsv.Host host, float left,
                        float right, float baseline) {
        float[] now = values(host.host);
        dot(canvas, left + 4f, baseline - 4f, green);
        float x = left + 14f;
        mono(12f, tempColor(now[2]));
        canvas.drawText(now[2] < 0 ? "-" : Math.round(now[2]) + "°C", x, baseline, text);
        x += 46f;
        if (now[3] >= 0f) {
            int b = Math.round(now[3]);
            int color = b < 20 ? red : b < 50 ? yellow : green;
            float bx = x;
            if (nerd != null) {
                String battery = host.batteryState == 'C' ? ICON_CHARGING
                    : host.batteryState == 'F' ? ICON_FULL
                    : glyph(ICON_BATTERY[Math.max(0, Math.min(10, (b + 5) / 10))]);
                icon(canvas, battery, bx, baseline, 12f, color);
                bx += 12f;
            }
            mono(12f, color);
            canvas.drawText(b + "%", bx, baseline, text);
        }
        x += 56f;
        float barW = Math.max(16f, (right - x) / 2f - 60f);
        x = meter(canvas, nerd != null ? ICON_RAM : "RAM", now[0], x, barW, baseline);
        meter(canvas, nerd != null ? ICON_DISK : "DSK", now[1], x + 8f, barW, baseline);
    }

    /** A label, a pill bar and its percentage; returns where the next one starts. */
    private float meter(@NonNull Canvas canvas, @NonNull String label, float pct, float x,
                        float barW, float baseline) {
        if (nerd != null && label.codePointAt(0) > 0xFFFF) icon(canvas, label, x, baseline, 12f, dim);
        else { mono(9.5f, dim); canvas.drawText(label, x, baseline - 1f, text); }
        x += nerd != null ? 16f : 22f;
        float barTop = baseline - 8f, barBottom = baseline - 2f;
        rect.set(x, barTop, x + barW, barBottom);
        fill.setColor(faint);
        canvas.drawRoundRect(rect, 3f, 3f, fill);
        if (pct > 0f) {
            rect.set(x, barTop, x + barW * Math.min(100f, pct) / 100f, barBottom);
            fill.setColor(level(pct));
            canvas.drawRoundRect(rect, 3f, 3f, fill);
        }
        x += barW + 6f;
        mono(12f, ink);
        String value = pct < 0 ? "-" : Math.round(pct) + "%";
        // Right-aligned in a fixed slot, so "8%" and "100%" end in one column.
        float slot = text.measureText("100%");
        canvas.drawText(value, x + slot - text.measureText(value), baseline, text);
        return x + slot;
    }

    // ----- the buttons -----------------------------------------------------------------------

    private void drawButtons(@NonNull Canvas canvas) {
        String[] labels = {"CLAUD3", "B1NGMENU"};
        String[] icons = {ICON_CLAUDE, ICON_MENU};
        int[] fills = {primary, tertiary};
        int[] inks = {onPrimary, onTertiary};
        for (int i = 0; i < 2; i++) {
            RectF box = buttons[i];
            fill.setColor(fills[i]);
            canvas.drawRoundRect(box, BTN_H / 2f, BTN_H / 2f, fill);
            if (pressed == i) {
                fill.setColor(ColorUtils.setAlphaComponent(inks[i], 0x29));
                canvas.drawRoundRect(box, BTN_H / 2f, BTN_H / 2f, fill);
            }
            big.setShader(null);
            big.setTypeface(pixel);
            big.setColor(inks[i]);
            big.setTextSize(15f);
            float labelW = big.measureText(labels[i]);
            float iconW = nerd != null ? 22f : 0f;
            float x = box.centerX() - (labelW + iconW) / 2f;
            float baseline = box.centerY() + 5.5f;
            if (nerd != null) icon(canvas, icons[i], x, baseline + 1f, 16f, inks[i]);
            canvas.drawText(labels[i], x + iconW, baseline, big);
        }
    }

    // ----- pieces --------------------------------------------------------------------------

    /** A name in pixel type {@code height} dp tall at its digits; returns its width. */
    private float bigName(@NonNull Canvas canvas, @NonNull String name, float x, float top,
                          float height, boolean online) {
        sizeName(height);
        big.getTextBounds("0123456789", 0, 10, bounds);
        if (online) {
            gradient(big, top, top + height);
        } else {
            big.setShader(null);
            big.setColor(pulseColor());
        }
        canvas.drawText(name, x, top - bounds.top, big);
        big.setShader(null);
        return big.measureText(name);
    }

    private float nameWidth(@NonNull String name, float height) {
        sizeName(height);
        return big.measureText(name);
    }

    private void sizeName(float height) {
        big.setTypeface(pixel);
        big.setTextSize(100f);
        big.getTextBounds("0123456789", 0, 10, bounds);
        big.setTextSize(height / Math.max(1, bounds.height()) * 100f);
    }

    /**
     * A history as a line over a soft fill, newest on the right, with a dot on the newest reading
     * and a dotted floor. {@code percent} scales 0..100 on a range that shows the shape (at
     * least ten points tall); otherwise the readings' own range.
     */
    private void graph(@NonNull Canvas canvas, @NonNull int[] values, float left, float top,
                       float right, float bottom, @ColorInt int color, boolean percent) {
        float width = right - left, height = bottom - top;
        if (width <= 4f || height <= 2f) return;
        stroke.setColor(faint);
        stroke.setStrokeWidth(1f);
        stroke.setPathEffect(dotted);
        canvas.drawLine(left, bottom, right, bottom, stroke);
        stroke.setPathEffect(null);
        int min = Integer.MAX_VALUE, max = -1, count = 0;
        for (int v : values) {
            if (v < 0) continue;
            min = Math.min(min, v);
            max = Math.max(max, v);
            count++;
        }
        if (count == 0) return;
        float span = Math.max(10f, max - min);
        float mid = (max + min) / 2f;
        float lo = mid - span * 0.6f, hi = mid + span * 0.6f;
        if (percent) {
            lo = Math.max(0f, lo);
            hi = Math.min(100f, Math.max(hi, lo + 10f));
        }
        float step = values.length > 1 ? width / (values.length - 1) : 0f;
        path.reset();
        area.reset();
        boolean open = false;
        float lastX = left, lastY = bottom, firstX = left;
        for (int i = 0; i < values.length; i++) {
            if (values[i] < 0) continue;
            float px = values.length > 1 ? left + i * step : right;
            float py = bottom - (values[i] - lo) / (hi - lo) * height;
            py = Math.max(top, Math.min(bottom, py));
            if (!open) {
                path.moveTo(px, py);
                area.moveTo(px, bottom);
                area.lineTo(px, py);
                firstX = px;
                open = true;
            } else {
                path.lineTo(px, py);
                area.lineTo(px, py);
            }
            lastX = px;
            lastY = py;
        }
        area.lineTo(lastX, bottom);
        area.lineTo(firstX, bottom);
        area.close();
        fill.setShader(new LinearGradient(0f, top, 0f, bottom,
            ColorUtils.setAlphaComponent(color, 0x55), ColorUtils.setAlphaComponent(color, 0x00),
            Shader.TileMode.CLAMP));
        canvas.drawPath(area, fill);
        fill.setShader(null);
        stroke.setColor(color);
        stroke.setStrokeWidth(1.6f);
        canvas.drawPath(path, stroke);
        fill.setColor(ColorUtils.setAlphaComponent(color, 0x44));
        canvas.drawCircle(lastX, lastY, 4.5f, fill);
        fill.setColor(color);
        canvas.drawCircle(lastX, lastY, 2.2f, fill);
    }

    private void dot(@NonNull Canvas canvas, float cx, float cy, @ColorInt int color) {
        fill.setShader(null);
        fill.setColor(color);
        canvas.drawCircle(cx, cy, 3.5f, fill);
    }

    private void icon(@NonNull Canvas canvas, @NonNull String glyph, float x, float baseline,
                      float size, @ColorInt int color) {
        if (nerd == null) return;
        text.setTypeface(nerd);
        text.setTextSize(size);
        text.setColor(color);
        canvas.drawText(glyph, x, baseline, text);
    }

    private void mono(float size, @ColorInt int color) {
        text.setTypeface(style.mono);
        text.setTextSize(size);
        text.setColor(color);
        text.setFakeBoldText(false);
    }

    @NonNull private String ellipsize(@NonNull String value, float width) {
        if (width <= 0f) return "";
        return TextUtils.ellipsize(value, text, width, TextUtils.TruncateAt.END).toString();
    }

    @NonNull private String offlineText(@Nullable FleetTsv.Host host) {
        if (host == null || host.lastSeenSec < 0 || nowSec <= 0) return "offline";
        return "offline · seen " + FleetTsv.duration(nowSec - host.lastSeenSec) + " ago";
    }

    /** Dim to red and back: the offline pulse's colour at this step. */
    @ColorInt private int pulseColor() {
        int step = pulse < PULSE_STEPS ? pulse : PULSE_STEPS * 2 - pulse;
        return ColorUtils.blendARGB(faint, red, step / (float) PULSE_STEPS);
    }

    @ColorInt private int level(float pct) {
        if (pct >= 90f) return red;
        if (pct >= 75f) return yellow;
        return green;
    }

    @ColorInt private int tempColor(float celsius) {
        if (celsius >= 85f) return red;
        if (celsius >= 70f) return yellow;
        return celsius < 0f ? dim : green;
    }
}
