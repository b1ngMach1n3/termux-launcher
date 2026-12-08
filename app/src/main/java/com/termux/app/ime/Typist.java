package com.termux.app.ime;

import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import java.util.Iterator;
import juloo.keyboard2.Config;
import juloo.keyboard2.KeyModifier;
import juloo.keyboard2.KeyValue;
import juloo.keyboard2.Pointers;

/**
 * Turns key presses into input for the app in front. Follows upstream Unexpected Keyboard's
 * KeyEventHandler (GPL-3), cut down to what the launcher's layout can produce.
 */
final class Typist implements Config.IKeyEventHandler
{
  /** What only the service can do. */
  interface Host
  {
    InputConnection connection();
    EditorInfo editor();
    void event(KeyValue.Event event);
    void tool(String toolId);
    /** The text on the clipboard, or null when it holds none (a picture, for instance). */
    CharSequence clipboardText();
    void notice(String message);
  }

  private final Host host;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Pointers.Modifiers mods = Pointers.Modifiers.EMPTY;
  private int metaState = 0;

  Typist(Host host)
  {
    this.host = host;
  }

  /** Forget held modifiers when the keyboard moves to another text box. */
  void reset()
  {
    handler.removeCallbacksAndMessages(null);
    mods = Pointers.Modifiers.EMPTY;
    metaState = 0;
  }

  @Override
  public void key_down(KeyValue key, boolean isSwipe)
  {
    if (key != null && key.getKind() == KeyValue.Kind.Slider)
      slide(key.getSlider(), 1);
  }

  @Override
  public void key_up(KeyValue key, Pointers.Modifiers pressed)
  {
    if (key == null)
      return;
    Pointers.Modifiers before = mods;
    updateModifiers(pressed);
    switch (key.getKind())
    {
      case Char: text(String.valueOf(key.getChar())); break;
      case String: text(key.getString()); break;
      case Keyevent: keyPress(key.getKeyevent()); break;
      case Event: host.event(key.getEvent()); break;
      case Editing: editing(key.getEditing()); break;
      case Slider: slide(key.getSlider(), key.getSliderRepeat()); break;
      case Macro: macro(key.getMacro(), 0, Pointers.Modifiers.EMPTY); break;
      case Launcher_tool: host.tool(key.getLauncherTool().toolId); break;
      default: break;
    }
    updateModifiers(before);
  }

  @Override
  public void mods_changed(Pointers.Modifiers pressed)
  {
    updateModifiers(pressed);
  }

  @Override
  public void suggestion_entered(String word)
  {
    text(word);
  }

  private void updateModifiers(Pointers.Modifiers next)
  {
    Iterator<KeyValue> released = mods.diff(next);
    while (released.hasNext())
      modifierKey(released.next(), false);
    Iterator<KeyValue> added = next.diff(mods);
    while (added.hasNext())
      modifierKey(added.next(), true);
    mods = next;
  }

  private void modifierKey(KeyValue key, boolean down)
  {
    if (key.getKind() != KeyValue.Kind.Modifier)
      return;
    switch (key.getModifier())
    {
      case CTRL:
        modifierEvent(KeyEvent.KEYCODE_CTRL_LEFT,
            KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_ON, down);
        break;
      case ALT:
        modifierEvent(KeyEvent.KEYCODE_ALT_LEFT,
            KeyEvent.META_ALT_LEFT_ON | KeyEvent.META_ALT_ON, down);
        break;
      case SHIFT:
        modifierEvent(KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.META_SHIFT_LEFT_ON | KeyEvent.META_SHIFT_ON, down);
        break;
      case META:
        modifierEvent(KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.META_META_LEFT_ON | KeyEvent.META_META_ON, down);
        break;
      default:
        break;
    }
  }

  private void modifierEvent(int code, int flags, boolean down)
  {
    if (down)
    {
      metaState |= flags;
      send(KeyEvent.ACTION_DOWN, code, metaState);
    }
    else
    {
      send(KeyEvent.ACTION_UP, code, metaState);
      metaState &= ~flags;
    }
  }

  private void send(int action, int code, int meta)
  {
    InputConnection conn = host.connection();
    if (conn == null)
      return;
    conn.sendKeyEvent(new KeyEvent(1, 1, action, code, 0, meta,
        KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
        KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE));
  }

  private void keyPress(int code, int meta)
  {
    send(KeyEvent.ACTION_DOWN, code, meta);
    send(KeyEvent.ACTION_UP, code, meta);
  }

  private void keyPress(int code)
  {
    if (code == KeyEvent.KEYCODE_ENTER && metaState == 0 && editorAction())
      return;
    keyPress(code, metaState);
  }

  /** Send / Search / Go in boxes that ask for it. Terminals do not, so they get a real Enter. */
  boolean editorAction()
  {
    EditorInfo info = host.editor();
    InputConnection conn = host.connection();
    if (info == null || conn == null
        || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0)
      return false;
    int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
    if (action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED)
      return false;
    return conn.performEditorAction(action);
  }

  /** A Ctrl+Alt shortcut, which is how the launcher's own shortcuts are typed. */
  void chord(int code, boolean shift)
  {
    int meta = KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_ON
        | KeyEvent.META_ALT_LEFT_ON | KeyEvent.META_ALT_ON;
    if (shift)
      meta |= KeyEvent.META_SHIFT_LEFT_ON | KeyEvent.META_SHIFT_ON;
    keyPress(code, meta);
  }

  private void text(CharSequence value)
  {
    InputConnection conn = host.connection();
    if (conn != null)
      conn.commitText(value, 1);
  }

  private void menu(int id)
  {
    InputConnection conn = host.connection();
    if (conn != null)
      conn.performContextMenuAction(id);
  }

  /** Terminals (Termux and the launcher) declare no input class. */
  private boolean inTerminal()
  {
    EditorInfo info = host.editor();
    return info != null && (info.inputType & InputType.TYPE_MASK_CLASS) == 0;
  }

  /**
   * Terminals ignore Android's copy and paste commands, so paste types the clipboard instead.
   * Typed text has no bracketed-paste guard, so anything that would run by itself is held back.
   */
  private void pasteIntoTerminal()
  {
    CharSequence clip = host.clipboardText();
    if (clip == null)
    {
      host.notice("No text copied. For a picture, long-press the terminal, then Paste");
      return;
    }
    String value = clip.toString().replaceAll("[\\r\\n]+$", "");
    if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0)
    {
      host.notice("Several lines: long-press the terminal, then Paste");
      return;
    }
    // Drop control characters (escape sequences and the like), keep tabs.
    value = value.replaceAll("[\\x00-\\x08\\x0b-\\x1f\\x7f-\\x9f]", "");
    if (!value.isEmpty())
      text(value);
  }

  void editing(KeyValue.Editing what)
  {
    if (inTerminal())
      switch (what)
      {
        case PASTE:
        case PASTE_PLAIN:
          pasteIntoTerminal();
          return;
        case COPY:
        case CUT:
          host.notice("In the terminal: long-press the text, then Copy");
          return;
        default:
          break;
      }
    int ctrl = metaState | KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_ON;
    switch (what)
    {
      case COPY: menu(android.R.id.copy); break;
      case PASTE: menu(android.R.id.paste); break;
      case CUT: menu(android.R.id.cut); break;
      case SELECT_ALL: menu(android.R.id.selectAll); break;
      case PASTE_PLAIN: menu(android.R.id.pasteAsPlainText); break;
      case UNDO: menu(android.R.id.undo); break;
      case REDO: menu(android.R.id.redo); break;
      case REPLACE: menu(android.R.id.replaceText); break;
      case SHARE: menu(android.R.id.shareText); break;
      case ASSIST: menu(android.R.id.textAssist); break;
      case AUTOFILL: menu(android.R.id.autofill); break;
      case DELETE_WORD: keyPress(KeyEvent.KEYCODE_DEL, ctrl); break;
      case FORWARD_DELETE_WORD: keyPress(KeyEvent.KEYCODE_FORWARD_DEL, ctrl); break;
      case SELECTION_CANCEL: cancelSelection(); break;
      case SPACE_BAR: text(" "); break;
      case BACKSPACE: keyPress(KeyEvent.KEYCODE_DEL); break;
    }
  }

  private ExtractedText extracted()
  {
    EditorInfo info = host.editor();
    InputConnection conn = host.connection();
    if (info == null || conn == null || inTerminal())
      return null;
    return conn.getExtractedText(new ExtractedTextRequest(), 0);
  }

  private void cancelSelection()
  {
    ExtractedText et = extracted();
    InputConnection conn = host.connection();
    if (et != null && conn != null)
      conn.setSelection(et.startOffset + et.selectionEnd, et.startOffset + et.selectionEnd);
  }

  /** Swipes along the space bar. */
  private void slide(KeyValue.Slider slider, int repeat)
  {
    switch (slider)
    {
      case Cursor_left: moveCursor(-repeat); break;
      case Cursor_right: moveCursor(repeat); break;
      case Cursor_up: arrows(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, repeat, 0); break;
      case Cursor_down: arrows(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, repeat, 0); break;
      case Selection_cursor_left:
        arrows(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, repeat,
            KeyEvent.META_SHIFT_LEFT_ON | KeyEvent.META_SHIFT_ON);
        break;
      case Selection_cursor_right:
        arrows(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, repeat,
            KeyEvent.META_SHIFT_LEFT_ON | KeyEvent.META_SHIFT_ON);
        break;
    }
  }

  private void arrows(int forward, int backward, int repeat, int extraMeta)
  {
    int code = repeat < 0 ? backward : forward;
    for (int i = Math.abs(repeat); i > 0; i--)
      keyPress(code, metaState | extraMeta);
  }

  /** Move inside the text box without letting focus jump away at either end. */
  private void moveCursor(int by)
  {
    ExtractedText et = extracted();
    InputConnection conn = host.connection();
    if (et != null && conn != null && et.text != null
        && (metaState & (KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON)) == 0)
    {
      int start = et.selectionStart;
      int end = et.selectionEnd;
      boolean selecting = start != end || (metaState & KeyEvent.META_SHIFT_ON) != 0;
      int max = et.text.length();
      end = Math.max(0, Math.min(max, end + by));
      if (!selecting)
        start = end;
      if (conn.setSelection(et.startOffset + start, et.startOffset + end))
        return;
    }
    arrows(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, by, 0);
  }

  /** Keys such as Fn+N, which stands for Ctrl then C. */
  private void macro(final KeyValue[] keys, int index, Pointers.Modifiers held)
  {
    if (index == 0)
      updateModifiers(Pointers.Modifiers.EMPTY);
    for (int i = index; i < keys.length; i++)
    {
      KeyValue key = KeyModifier.modify_no_modmap(keys[i], held);
      if (key == null)
        continue;
      if (key.hasFlagsAny(KeyValue.FLAG_LATCH))
      {
        if (!key.hasFlagsAny(KeyValue.FLAG_SPECIAL))
          held = Pointers.Modifiers.EMPTY;
        held = held.with_extra_mod(key);
      }
      else
      {
        key_down(key, false);
        key_up(key, held);
        held = Pointers.Modifiers.EMPTY;
      }
    }
  }
}
