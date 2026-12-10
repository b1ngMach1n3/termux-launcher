package com.termux.app.ime;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;

import com.termux.app.chrome.GlassLook;
import com.termux.app.chrome.WallpaperFrostStill;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardColorScheme;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardLayoutSource;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardPaletteFactory;
import com.termux.app.terminal.inappkeyboard.KeyboardSymbolIcons;
import com.termux.shared.termux.font.FileTypefaces;
import com.termux.shared.termux.font.NerdFontSpans;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

import java.io.File;

import juloo.keyboard2.Config;
import juloo.keyboard2.KeyValue;
import juloo.keyboard2.Keyboard2View;
import juloo.keyboard2.KeyboardData;
import juloo.keyboard2.LayoutModifier;
import juloo.keyboard2.Theme;

/**
 * The launcher's keyboard as an ordinary Android keyboard, for every app. It reads the launcher's
 * own keyboard settings (layout, extra keys, theme, colour scheme, size, glass opacity and blur),
 * so it looks like the in-app keyboard and follows it when those settings change.
 *
 * <p>Key handling comes from the standalone "Launcher Keyboard" 1.2 ({@link Typist}). The glass
 * behind the keys is the launcher's keyboard glass colour at the keyboard surface's opacity, over
 * the system's window blur where the device offers it (Android 12+).
 */
public final class LauncherImeService extends InputMethodService implements Typist.Host {

    private final Typist mTypist = new Typist(this);
    private TermuxAppSharedPreferences mPreferences;
    private ClipboardManager mClipboard;
    private Keyboard2View mKeys;
    private GlassSheet mSheet;
    private KeyboardData mTextLayout;
    private KeyboardData mNumberLayout;
    private LayoutModifier.LayoutOptions mLayoutOptions;
    /** What the view was built from; a change rebuilds it on the next show. */
    private String mBuiltFrom;

    private final ClipboardManager.OnPrimaryClipChangedListener mClipListener = () -> {
        updatePasteIcon();
        // The default keyboard may read the clipboard: every copy joins the launcher's history.
        CharSequence text = clipboardText();
        if (text != null)
            com.termux.app.terminal.ClipboardHistory.get(this).record(text.toString());
    };
    private com.termux.app.terminal.inappkeyboard.ClipboardPanelView mClipPanel;
    private Theme.Palette mPalette;
    private int mGlassArgb;

    @Override
    public void onCreate() {
        super.onCreate();
        mPreferences = TermuxAppSharedPreferences.build(this);
        mClipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (mClipboard != null)
            mClipboard.addPrimaryClipChangedListener(mClipListener);
    }

    @Override
    public void onDestroy() {
        if (mClipboard != null)
            mClipboard.removePrimaryClipChangedListener(mClipListener);
        mTypist.reset();
        super.onDestroy();
    }

    @Override
    public View onCreateInputView() {
        mBuiltFrom = settingsSignature();
        Config.Builder builder = new Config.Builder(getResources(), mTypist);
        builder.hapticEnabled = mPreferences.isInAppKeyboardHapticsEnabled()
            && mPreferences.isAppHapticsEnabled();
        builder.keySoundEnabled = mPreferences.isInAppKeyboardKeySoundEnabled();
        builder.labelFont = labelFont();
        builder.symbolFont = NerdFontSpans.typeface(this);
        builder.symbolIcons = new KeyboardSymbolIcons(this);

        Theme.Palette palette = palette();
        mPalette = palette;
        mKeys = new Keyboard2View(this, builder.build(), palette);
        float density = getResources().getDisplayMetrics().density;
        mKeys.setHeightScale(mPreferences.getInAppKeyboardHeightScale());
        mKeys.setKeyMarginScale(mPreferences.getInAppKeyboardKeyMarginScale());
        mKeys.setLabelScale(mPreferences.getTextSizeScale());
        float radiusDp = mPreferences.getInAppKeyboardKeyCornerRadiusDp();
        mKeys.setKeyCornerRadiusOverride(radiusDp < 0f ? -1f : radiusDp * density);
        int keyOpacity = mPreferences.getInAppKeyboardKeyOpacity();
        mKeys.setKeyOpacity(keyOpacity < 0 ? -1f : keyOpacity / 100f);
        // Android lays an input view out twice; the second pass measures against the keyboard's
        // own window, so cap the height against the screen or the keys come out squashed.
        mKeys.setHeightCapReferencePx(getResources().getDisplayMetrics().heightPixels);

        mLayoutOptions = InAppKeyboardLayoutSource.textLayoutOptions(
            mPreferences.getInAppKeyboardExtraKeys());
        mTextLayout = mainLayout();
        mNumberLayout = bundled(juloo.keyboard2.R.xml.numeric);
        mKeys.setKeyboard(mTextLayout);

        mClipPanel = null;
        mSheet = new GlassSheet(this);
        // Suggested words ride on the same glass, over the keys, while typing in other apps.
        mStrip = new SuggestionStrip(this, palette.labelColor, this::pickSuggestion);
        mStrip.setVisibility(View.GONE);
        android.widget.LinearLayout column = new android.widget.LinearLayout(this);
        column.setOrientation(android.widget.LinearLayout.VERTICAL);
        column.addView(mStrip);
        column.addView(mKeys, new android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        mSheet.addView(column, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        applyGlass(palette);
        // Android can bring the strip under the keys back on a later layout (seen over the
        // launcher's Home page); look again whenever the keyboard's window lays out.
        final GlassSheet sheet = mSheet;
        sheet.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (sheet == mSheet) sheet.setNavHidden(hideNavFrame(sheet.getRootView()));
        });
        return mSheet;
    }

    /** The user's own layout file when there is one that parses, else the launcher's QWERTY. */
    private KeyboardData mainLayout() {
        File file = new File(com.termux.shared.termux.TermuxConstants.TERMUX_DATA_HOME_DIR_PATH
            + "/keyboard/layout.xml");
        if (file.isFile()) {
            try {
                return InAppKeyboardLayoutSource.parseText(getResources(),
                    new String(java.nio.file.Files.readAllBytes(file.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8), mLayoutOptions);
            } catch (Exception ignored) {
                // A broken file falls back to the bundled layout, as the launcher's does.
            }
        }
        return bundled(juloo.keyboard2.R.xml.termux_launcher_qwerty);
    }

    private KeyboardData bundled(int resId) {
        return InAppKeyboardLayoutSource.loadBundled(getResources(), resId, mLayoutOptions);
    }

    private Typeface labelFont() {
        String path = mPreferences.getInAppKeyboardFontPath();
        if (path != null && !path.isEmpty() && new File(path).isFile()) {
            try {
                Typeface face = FileTypefaces.load(new File(path));
                if (!com.termux.app.branding.T3x0Typeface.isSystemDefault(face))
                    return face;
            } catch (RuntimeException ignored) {
                // Unreadable font: the bundled one, as in the launcher.
            }
        }
        return NerdFontSpans.typeface(this);
    }

    /** The launcher's glass palette for its keyboard, with the user's colour scheme on top. */
    private Theme.Palette palette() {
        String theme = mPreferences.getInAppKeyboardTheme();
        Theme.Palette palette = InAppKeyboardPaletteFactory.createGlass(
            InAppKeyboardPaletteFactory.glassInputs(this, theme, GlassLook.of(mPreferences),
                new int[0], mPreferences.getInAppKeyboardKeyOpacity(),
                InAppKeyboardPaletteFactory.TONE_ANY));
        InAppKeyboardColorScheme scheme = InAppKeyboardColorScheme.fromJson(
            InAppKeyboardPaletteFactory.defaultEditorSwatches(this),
            mPreferences.getInAppKeyboardColorScheme());
        if (scheme.shouldApplyImportedPalette(theme))
            palette = scheme.applyToPalette(palette);
        return palette;
    }

    /** Paints the sheet and asks the system to blur what lies behind the keyboard. */
    private void applyGlass(Theme.Palette palette) {
        int page = TermuxAppSharedPreferences.terminalPageId();
        int base = InAppKeyboardPaletteFactory.resolveGlassBase(this, GlassLook.of(mPreferences));
        int bed = Color.alpha(palette.keyboardBackground) == 0 ? base
            : ColorUtils.compositeColors(palette.keyboardBackground, base);
        int opacity = mPreferences.getInAppKeyboardBackgroundOpacity(page);
        int alpha = Math.round(255 * Math.max(0, Math.min(100, opacity)) / 100f);
        float density = getResources().getDisplayMetrics().density;
        int blurPx = Math.round(mPreferences.getInAppKeyboardBlurRadius(page) * density);
        mGlassArgb = bed;
        mSheet.setGlass(ColorUtils.setAlphaComponent(bed, alpha));

        Window window = getWindow().getWindow();
        if (window == null)
            return;
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            // Edge to edge: the sheet's glass fills the navigation bar, so no band sits under it.
            window.setDecorFitsSystemWindows(false);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        } else {
            window.setNavigationBarColor(ColorUtils.setAlphaComponent(bed, Math.max(alpha, 0xE0)));
        }
        // Glass in other apps (Keyboard settings): a blurred still of the wallpaper on screen, the
        // app itself through the tint, or Android's live blur, which re-blurs the app behind for
        // every key typed into it.
        String mode = ImeGlassMode.get(this);
        boolean still = ImeGlassMode.WALLPAPER.equals(mode);
        if (Build.VERSION.SDK_INT >= 31)
            window.setBackgroundBlurRadius(ImeGlassMode.LIVE_BLUR.equals(mode) ? blurPx : 0);
        if (still) {
            // Opaque until the still lands, and if it never does (a live wallpaper, or no leave
            // to read the phone's): never a sharp ghost of whatever lies behind.
            mSheet.setGlass(ColorUtils.setAlphaComponent(bed, 255));
            loadFrost(mPreferences.getInAppKeyboardBlurRadius(page), ColorUtils.setAlphaComponent(bed, alpha));
        } else {
            mSheet.setFrost(null, 0, 0);
        }
    }

    /** The last still made, kept across views; rebuilt when the picture, blur or screen change. */
    private static Bitmap sFrost;
    private static String sFrostKey;

    private void loadFrost(int blurDp, int tint) {
        android.graphics.Rect screen = screenBounds();
        int w = screen.width(), h = screen.height();
        String key = WallpaperFrostStill.identity(this, mPreferences)
            + "|" + blurDp + "|" + w + "x" + h;
        final GlassSheet sheet = mSheet;
        if (key.equals(sFrostKey)) {
            if (sFrost != null) {
                sheet.setFrost(sFrost, w, h);
                sheet.setGlass(tint);
            }
            return;
        }
        final Context app = getApplicationContext();
        final TermuxAppSharedPreferences preferences = mPreferences;
        new Thread(() -> {
            Bitmap frost = WallpaperFrostStill.blurred(app, preferences, w, h, blurDp);
            sheet.post(() -> {
                sFrost = frost;
                sFrostKey = key;
                if (sheet != mSheet || frost == null) return;
                sheet.setFrost(frost, w, h);
                sheet.setGlass(tint);
            });
        }, "ime-frost").start();
    }

    private android.graphics.Rect screenBounds() {
        android.view.WindowManager wm = getSystemService(android.view.WindowManager.class);
        if (Build.VERSION.SDK_INT >= 30)
            return wm.getMaximumWindowMetrics().getBounds();
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new android.graphics.Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    /**
     * Hides the strip Android draws under a keyboard in gesture navigation (the hide chevron and
     * the switcher globe); both live on the keyboard's own keys instead.
     * shortcut: finds the framework's NavigationBarFrame by class name, no public API exists;
     * if a later Android renames it, the strip simply shows again.
     */
    private void hideImeNavBar() {
        if (mSheet == null) return;
        final GlassSheet sheet = mSheet;
        sheet.post(() -> sheet.setNavHidden(hideNavFrame(sheet.getRootView())));
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        hideImeNavBar();
    }

    private static boolean hideNavFrame(View view) {
        if (view.getClass().getName().endsWith("NavigationBarFrame")) {
            view.setVisibility(View.GONE);
            return true;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (hideNavFrame(group.getChildAt(i))) return true;
        }
        return false;
    }

    /** Everything the view is built from, so a settings change in the launcher shows next time. */
    private String settingsSignature() {
        int page = TermuxAppSharedPreferences.terminalPageId();
        return mPreferences.getInAppKeyboardTheme() + '|' + mPreferences.getInAppKeyboardColorScheme()
            + '|' + mPreferences.getInAppKeyboardExtraKeys() + '|' + mPreferences.getInAppKeyboardFontPath()
            + '|' + mPreferences.getInAppKeyboardHeightScale() + '|' + mPreferences.getInAppKeyboardKeyMarginScale()
            + '|' + mPreferences.getInAppKeyboardKeyCornerRadiusDp() + '|' + mPreferences.getInAppKeyboardKeyOpacity()
            + '|' + mPreferences.getTextSizeScale() + '|' + mPreferences.getInAppKeyboardBackgroundOpacity(page)
            + '|' + mPreferences.getInAppKeyboardBlurRadius(page) + '|' + GlassLook.of(mPreferences).hashCode()
            + '|' + InAppKeyboardPaletteFactory.signature(this)
            // A new picture on the wall makes a new still under the keys.
            + '|' + ImeGlassMode.get(this)
            + '|' + WallpaperFrostStill.identity(this, mPreferences)
            + '|' + mPreferences.isInAppKeyboardHapticsEnabled() + mPreferences.isAppHapticsEnabled()
            + mPreferences.isInAppKeyboardKeySoundEnabled();
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        mTypist.reset();
        if (mKeys == null)
            return;
        if (!restarting && !settingsSignature().equals(mBuiltFrom)) {
            // Settings moved in the launcher since the view was built: build it again.
            setInputView(onCreateInputView());
        }
        // Square under the launcher's own extra-keys bar so the two read as one surface.
        mSheet.setRounded(!getPackageName().equals(info.packageName));
        hideImeNavBar();
        int type = info.inputType & InputType.TYPE_MASK_CLASS;
        boolean number = type == InputType.TYPE_CLASS_NUMBER || type == InputType.TYPE_CLASS_PHONE
            || type == InputType.TYPE_CLASS_DATETIME;
        if (!restarting)
            mKeys.setKeyboard(number ? mNumberLayout : mTextLayout);
        updatePasteIcon();
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        mSuggest = type == InputType.TYPE_CLASS_TEXT
            && !getPackageName().equals(info.packageName)
            && variation != InputType.TYPE_TEXT_VARIATION_PASSWORD
            && variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            && variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            && (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0;
        mStrip.setVisibility(mSuggest ? View.VISIBLE : View.GONE);
        refreshSuggestions();
    }

    private SuggestionStrip mStrip;
    private boolean mSuggest;
    /** The word right before the cursor that the strip's words would replace. */
    private String mTyped = "";

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
            candidatesStart, candidatesEnd);
        refreshSuggestions();
    }

    private void refreshSuggestions() {
        if (!mSuggest || mStrip == null) return;
        InputConnection conn = getCurrentInputConnection();
        CharSequence before = conn == null ? null : conn.getTextBeforeCursor(48, 0);
        mTyped = trailingWord(before);
        juloo.cdict.Cdict dict = WordSuggestions.dictionary(this, this::refreshSuggestions);
        mStrip.show(WordSuggestions.suggest(dict, mTyped));
    }

    /** The letters (and apostrophes) that end {@code text}: the word the cursor sits after. */
    static String trailingWord(CharSequence text) {
        if (text == null) return "";
        int i = text.length();
        while (i > 0 && (Character.isLetter(text.charAt(i - 1)) || text.charAt(i - 1) == '\''))
            i--;
        return text.subSequence(i, text.length()).toString();
    }

    private void pickSuggestion(String word) {
        InputConnection conn = getCurrentInputConnection();
        if (conn == null) return;
        conn.beginBatchEdit();
        conn.deleteSurroundingText(mTyped.length(), 0);
        conn.commitText(word + " ", 1);
        conn.endBatchEdit();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        mTypist.reset();
        if (mKeys != null)
            mKeys.resetInputState();
    }

    /** Keep typing in the app itself, also in landscape. */
    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    private void updatePasteIcon() {
        if (mKeys == null || mClipboard == null)
            return;
        ClipDescription clip = mClipboard.getPrimaryClipDescription();
        mKeys.setPasteShowsPicture(clip != null && clip.hasMimeType("image/*"));
    }

    @Override
    public InputConnection connection() {
        return getCurrentInputConnection();
    }

    @Override
    public EditorInfo editor() {
        return getCurrentInputEditorInfo();
    }

    @Override
    public void event(KeyValue.Event event) {
        switch (event) {
            case SWITCH_TEXT:
            case SWITCH_BACK_EMOJI:
            case SWITCH_BACK_CLIPBOARD:
                hideClipboardPanel();
                mKeys.setKeyboard(mTextLayout);
                break;
            case SWITCH_NUMERIC:
                mKeys.setKeyboard(mNumberLayout);
                break;
            case SWITCH_GREEKMATH:
                mKeys.setKeyboard(bundled(juloo.keyboard2.R.xml.greekmath));
                break;
            case CAPS_LOCK:
                mKeys.setShiftLocked(true);
                break;
            case SWITCH_CLIPBOARD:
                showClipboardPanel();
                break;
            case CONFIG:
                openKeyboardSettings();
                break;
            case ACTION:
                mTypist.editorAction();
                break;
            case HIDE_SELF:
                requestHideSelf(0);
                break;
            case SWITCH_VOICE_TYPING:
            case SWITCH_VOICE_TYPING_CHOOSER:
                voiceTyping();
                break;
            case CHANGE_METHOD_PREV:
            case CHANGE_METHOD_NEXT:
                previousKeyboard();
                break;
            default:
                inputMethods().showInputMethodPicker();
                break;
        }
    }

    /** The launcher's clipboard history, laid over the keys as the in-app keyboard shows it. */
    private void showClipboardPanel() {
        if (mSheet == null || mKeys == null || mClipPanel != null) return;
        // In the keyboard's own colours: its glass, made opaque, and its key labels.
        com.termux.app.terminal.inappkeyboard.ClipboardPanelView.Palette colors =
            new com.termux.app.terminal.inappkeyboard.ClipboardPanelView.Palette(
                ColorUtils.setAlphaComponent(mGlassArgb, 255), mPalette.labelColor,
                mPalette.subLabelColor, mPalette.actionKeyBackground);
        mClipPanel = new com.termux.app.terminal.inappkeyboard.ClipboardPanelView(this, colors,
            false, new com.termux.app.terminal.inappkeyboard.ClipboardPanelView.Listener() {
                @Override public void onPasteRequested(@androidx.annotation.NonNull String text) {
                    InputConnection conn = getCurrentInputConnection();
                    if (conn != null) conn.commitText(text, 1);
                    hideClipboardPanel();
                }
                @Override public void onCloseRequested() {
                    hideClipboardPanel();
                }
            });
        mClipPanel.bind(com.termux.app.terminal.ClipboardHistory.get(this));
        // On the keyboard's own glass (wallpaper, see-through or blur), the keys hidden under it.
        mClipPanel.setFill(Color.TRANSPARENT);
        mKeys.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, mKeys.getHeight());
        lp.gravity = android.view.Gravity.BOTTOM;
        mSheet.addView(mClipPanel, lp);
    }

    private void hideClipboardPanel() {
        if (mClipPanel == null) return;
        if (mSheet != null) mSheet.removeView(mClipPanel);
        mClipPanel = null;
        if (mKeys != null) mKeys.setVisibility(View.VISIBLE);
    }

    /** The gear: the launcher's Keyboard settings, which the system keyboard reads too. */
    private void openKeyboardSettings() {
        android.content.Intent intent = com.termux.app.activities.SettingsActivity.createFragmentIntent(
            this, com.termux.app.fragments.settings.termux.KeyboardPreferencesFragment.class,
            com.termux.R.string.termux_keyboard_preferences_title);
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        requestHideSelf(0);
        startActivity(intent);
    }

    @Override
    public void tool(String toolId) {
        if ("app.command_palette".equals(toolId))
            mTypist.chord(KeyEvent.KEYCODE_P, true);
        else if ("window.previous".equals(toolId))
            mTypist.chord(KeyEvent.KEYCODE_DPAD_LEFT, false);
        else if ("window.next".equals(toolId))
            mTypist.chord(KeyEvent.KEYCODE_DPAD_RIGHT, false);
        else if ("session.previous".equals(toolId))
            mTypist.chord(KeyEvent.KEYCODE_DPAD_UP, false);
        else if ("session.next".equals(toolId))
            mTypist.chord(KeyEvent.KEYCODE_DPAD_DOWN, false);
        else if ("voice.dictate".equals(toolId))
            voiceTyping();
        else if ("keyboard.hide".equals(toolId))
            requestHideSelf(0);
    }

    @Override
    public CharSequence clipboardText() {
        ClipData clip = mClipboard == null ? null : mClipboard.getPrimaryClip();
        return clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
    }

    @Override
    public void notice(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private InputMethodManager inputMethods() {
        return (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private void previousKeyboard() {
        if (Build.VERSION.SDK_INT >= 28 && switchToPreviousInputMethod())
            return;
        inputMethods().showInputMethodPicker();
    }

    /** The mic key hands over to the phone's voice typing, if one is turned on. */
    private void voiceTyping() {
        InputMethodManager imm = inputMethods();
        for (InputMethodInfo method : imm.getEnabledInputMethodList())
            for (InputMethodSubtype subtype : imm.getEnabledInputMethodSubtypeList(method, true))
                if ("voice".equals(subtype.getMode())) {
                    if (Build.VERSION.SDK_INT >= 28)
                        switchInputMethod(method.getId(), subtype);
                    else
                        imm.setInputMethodAndSubtype(getWindow().getWindow().getAttributes().token,
                            method.getId(), subtype);
                    return;
                }
        Toast.makeText(this, "Turn on Google voice typing in keyboard settings",
            Toast.LENGTH_LONG).show();
    }
}
