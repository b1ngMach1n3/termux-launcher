package com.termux.app.ime;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TrailingWordTest {

    @Test
    public void takesTheWordBeforeTheCursor() {
        assertEquals("wor", LauncherImeService.trailingWord("hello wor"));
        assertEquals("don't", LauncherImeService.trailingWord("I don't"));
        assertEquals("", LauncherImeService.trailingWord("hello "));
        assertEquals("", LauncherImeService.trailingWord(null));
        assertEquals("ça", LauncherImeService.trailingWord("1,ça"));
    }
}
