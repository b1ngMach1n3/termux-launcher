package com.termux.app.ime;

import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import juloo.cdict.Cdict;
import juloo.keyboard2.ComposeKey;
import juloo.keyboard2.ComposeKeyData;

/**
 * Word suggestions as Unexpected Keyboard makes them (suggestions/Suggestions.java): its cdict
 * dictionaries, for the phone's language, fetched once from the project's dictionary repo and
 * kept under the app's files. A download is checked against the SHA-256 the keyboard ships
 * before the native code ever parses it.
 */
final class WordSuggestions {

    static final int MAX = 3;
    private static final String REPO =
        "https://raw.githubusercontent.com/Julow/Unexpected-Keyboard-dictionaries/refs/heads/main";

    private static Cdict sMain, sEmoji;
    private static String sLoaded;
    private static String sLoading;

    private WordSuggestions() {}

    /**
     * The phone's dictionary when it is loaded, else null: the first ask starts loading it (and
     * fetching it, once) off the main thread, and {@code ready} runs on the main thread after.
     */
    @Nullable
    static Cdict dictionary(Context context, Runnable ready) {
        String name = dictionaryFor(context.getResources(), Locale.getDefault());
        if (name == null) return null;
        if (name.equals(sLoaded)) return sMain;
        if (name.equals(sLoading)) return null;
        sLoading = name;
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Cdict[] dicts = null;
            try {
                dicts = Cdict.of_bytes(bytes(app, name));
            } catch (Throwable ignored) {
                // Offline or a bad file: no suggestions now, another try on the next field.
            }
            Cdict[] got = dicts;
            main.post(() -> {
                sLoading = null;
                if (got == null) return;
                sMain = find(got, "main");
                sEmoji = find(got, "emoji");
                sLoaded = name;
                ready.run();
            });
        }, "ime-dictionary").start();
        return null;
    }

    /** Up to {@link #MAX} words for the one being typed, best first; the emoji one last. */
    static List<String> suggest(Cdict dict, String typed) {
        List<String> out = new ArrayList<>();
        if (dict == null || typed.length() < 2) return out;
        boolean upper = Character.isUpperCase(typed.charAt(0));
        String word = substitute(typed);
        Cdict.Result r = dict.find(word);
        if (r.found) out.add(dict.word(r.index));
        int[] suffixes = dict.suffixes(r, MAX);
        int[] dist = (word.length() < 3 || out.size() + 1 >= MAX) ? new int[0]
            : dict.distance(word, 1, MAX);
        for (int j = 0; j < MAX && out.size() < MAX; j++) {
            if (suffixes.length > j) add(out, dict.word(suffixes[j]));
            if (dist.length > j && out.size() < MAX) add(out, dict.word(dist[j]));
        }
        if (upper)
            for (int i = 0; i < out.size(); i++)
                out.set(i, out.get(i).substring(0, 1).toUpperCase() + out.get(i).substring(1));
        if (sEmoji != null && word.length() >= 3) {
            Cdict.Result e = sEmoji.find(word);
            int[] s = e.found ? null : sEmoji.suffixes(e, 1);
            String emoji = e.found ? sEmoji.word(e.index) : s.length > 0 ? sEmoji.word(s[0]) : null;
            if (emoji != null) out.add(emoji);
        }
        return out;
    }

    private static void add(List<String> out, String w) {
        if (!out.contains(w)) out.add(w);
    }

    /** The substitutions the dictionaries were built with, so a missing accent still matches. */
    private static String substitute(String w) {
        StringBuilder b = new StringBuilder(w);
        for (int i = 0; i < b.length(); i++) {
            char r = ComposeKey.transform_char(ComposeKeyData.substitutions, b.charAt(i));
            if (r != 0) b.setCharAt(i, r);
        }
        return b.toString();
    }

    @Nullable
    private static Cdict find(Cdict[] dicts, String name) {
        for (Cdict d : dicts) if (d.name.equals(name)) return d;
        return null;
    }

    /** The shipped dictionary for {@code locale}: exact, then the language, then any of its regions. */
    @Nullable
    static String dictionaryFor(Resources res, Locale locale) {
        String[] names = res.getStringArray(juloo.keyboard2.R.array.dictionaries_locale);
        List<String> all = Arrays.asList(names);
        String lang = locale.getLanguage();
        String exact = lang + "_" + locale.getCountry();
        if (all.contains(exact)) return exact;
        if (all.contains(lang)) return lang;
        if (lang.equals("en")) return "en_US";
        for (String n : names) if (n.startsWith(lang + "_")) return n;
        return null;
    }

    private static byte[] bytes(Context context, String name) throws Exception {
        File file = new File(new File(context.getFilesDir(), "dictionaries"), name + ".dict");
        if (file.isFile()) return Files.readAllBytes(file.toPath());
        HttpURLConnection con = (HttpURLConnection)
            new URL(REPO + "/v" + Cdict.format_version() + "/" + name + ".dict").openConnection();
        // Stored gzipped at rest: ask for the file as it is and unpack it here.
        con.setRequestProperty("Accept-Encoding", "identity");
        con.setConnectTimeout(15000);
        con.setReadTimeout(30000);
        byte[] data;
        try (InputStream in = new GZIPInputStream(con.getInputStream())) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
            data = buf.toByteArray();
        } finally {
            con.disconnect();
        }
        if (!Arrays.equals(MessageDigest.getInstance("SHA-256").digest(data), sha256(context, name)))
            throw new SecurityException("dictionary checksum mismatch: " + name);
        file.getParentFile().mkdirs();
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(file)) throw new java.io.IOException("cannot store " + file);
        return data;
    }

    private static byte[] sha256(Context context, String name) {
        Resources res = context.getResources();
        int i = Arrays.asList(res.getStringArray(juloo.keyboard2.R.array.dictionaries_locale)).indexOf(name);
        return Base64.decode(res.getStringArray(juloo.keyboard2.R.array.dictionaries_sha256)[i], Base64.DEFAULT);
    }
}
