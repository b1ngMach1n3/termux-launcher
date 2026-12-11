package com.termux.app.launcher.widget.builtin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The fleet file the server pushes to the phone ({@code ~/.cache/b1ng-fleet.tsv}), one host per
 * line, space-separated: host, online (1/0), ram%, disk%, disk used KB, disk total KB, memory used
 * KB, memory total KB, temperature °C, uptime s, last seen (epoch s), RAM history (CSV), battery %,
 * battery state (C/F/D), temperature history (CSV), disk history (CSV). Any field may be {@code -}
 * or missing; a field that does not read is {@link #UNKNOWN}, never an error.
 */
final class FleetTsv {
    static final int UNKNOWN = -1;

    /** The server: drawn as the big card, and the one whose silence the banner reports. */
    static final String SERVER = "b1ngserver";
    /** The fleet's hosts in their order, and the short names the dashboard draws. */
    static final List<String> ORDER = Collections.unmodifiableList(Arrays.asList(
        SERVER, "b1ngmach1n3", "b1ngt3x", "b1ngn1x", "b1ng0n3"));
    private static final String[] ALIASES = {"S3R", "M13", "T3X", "N1X", "0N3"};

    static final class Host {
        @NonNull final String host;
        final boolean online;
        final int ramPct, diskPct;
        final long diskUsedKb, diskTotalKb, memUsedKb, memTotalKb;
        final int tempC;
        final long uptimeSec, lastSeenSec;
        final int batteryPct;
        /** 'C' charging, 'F' full, 'D' on battery, '-' unknown. */
        final char batteryState;
        @NonNull final int[] ramHist, tempHist, diskHist;

        Host(@NonNull String host, boolean online, int ramPct, int diskPct, long diskUsedKb,
             long diskTotalKb, long memUsedKb, long memTotalKb, int tempC, long uptimeSec,
             long lastSeenSec, @NonNull int[] ramHist, int batteryPct, char batteryState,
             @NonNull int[] tempHist, @NonNull int[] diskHist) {
            this.host = host; this.online = online; this.ramPct = ramPct; this.diskPct = diskPct;
            this.diskUsedKb = diskUsedKb; this.diskTotalKb = diskTotalKb;
            this.memUsedKb = memUsedKb; this.memTotalKb = memTotalKb; this.tempC = tempC;
            this.uptimeSec = uptimeSec; this.lastSeenSec = lastSeenSec; this.ramHist = ramHist;
            this.batteryPct = batteryPct; this.batteryState = batteryState;
            this.tempHist = tempHist; this.diskHist = diskHist;
        }

        @NonNull String alias() { return aliasOf(host); }

        /** The same host marked offline, its last readings and histories kept. */
        @NonNull Host offline() {
            return new Host(host, false, ramPct, diskPct, diskUsedKb, diskTotalKb, memUsedKb,
                memTotalKb, tempC, uptimeSec, lastSeenSec, ramHist, batteryPct, batteryState,
                tempHist, diskHist);
        }
    }

    private FleetTsv() { }

    /** Every readable line of {@code text}, in file order; blank lines are skipped. */
    @NonNull static List<Host> parse(@Nullable String text) {
        List<Host> hosts = new ArrayList<>();
        if (text == null) return hosts;
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String[] f = trimmed.split("\\s+");
            hosts.add(new Host(f[0], "1".equals(field(f, 1)), (int) number(f, 2),
                (int) number(f, 3), number(f, 4), number(f, 5), number(f, 6), number(f, 7),
                (int) number(f, 8), number(f, 9), number(f, 10), history(field(f, 11)),
                (int) number(f, 12), state(field(f, 13)), history(field(f, 14)),
                history(field(f, 15))));
        }
        return hosts;
    }

    /**
     * The order the cards are drawn in: the server first, then the online hosts, then the
     * offline ones, each in {@link #ORDER}; hosts the order does not know come last.
     */
    @NonNull static List<Host> ordered(@NonNull List<Host> hosts) {
        List<Host> out = new ArrayList<>();
        for (Host h : hosts) if (SERVER.equals(h.host)) out.add(h);
        for (int pass = 0; pass < 2; pass++) {
            boolean online = pass == 0;
            for (String name : ORDER.subList(1, ORDER.size())) {
                for (Host h : hosts) if (h.host.equals(name) && h.online == online) out.add(h);
            }
        }
        for (Host h : hosts) if (!ORDER.contains(h.host)) out.add(h);
        return out;
    }

    /** "S3R" for b1ngserver; a host the fleet does not know keeps its own name, upper-cased. */
    @NonNull static String aliasOf(@NonNull String host) {
        int i = ORDER.indexOf(host);
        return i >= 0 ? ALIASES[i] : host.toUpperCase(Locale.ROOT);
    }

    /** "1d11h", "3h12m", "5m", as the terminal dashboard wrote ages and uptimes. */
    @NonNull static String duration(long seconds) {
        long s = Math.max(0L, seconds);
        if (s >= 86400L) return (s / 86400L) + "d" + (s % 86400L / 3600L) + "h";
        if (s >= 3600L) return (s / 3600L) + "h" + (s % 3600L / 60L) + "m";
        return (s / 60L) + "m";
    }

    /** "5.2G" for kilobytes, whole gigabytes from 100G up; "-" when unknown. */
    @NonNull static String gib(long kb) {
        if (kb < 0) return "-";
        if (kb >= 104857600L) return (kb / 1048576L) + "G";
        return (kb / 1048576L) + "." + (kb % 1048576L * 10L / 1048576L) + "G";
    }

    @Nullable private static String field(@NonNull String[] f, int i) {
        return i < f.length ? f[i] : null;
    }

    private static long number(@NonNull String[] f, int i) {
        String value = field(f, i);
        if (value == null) return UNKNOWN;
        try {
            long n = Long.parseLong(value);
            return n < 0 ? UNKNOWN : n;
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }
    }

    private static char state(@Nullable String value) {
        if (value == null || value.length() != 1) return '-';
        char c = value.charAt(0);
        return c == 'C' || c == 'F' || c == 'D' ? c : '-';
    }

    /** The CSV's samples, oldest first; a sample that does not read is {@link #UNKNOWN}. */
    @NonNull static int[] history(@Nullable String csv) {
        if (csv == null || csv.isEmpty() || "-".equals(csv)) return new int[0];
        String[] parts = csv.split(",");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Math.max(UNKNOWN, Integer.parseInt(parts[i].trim()));
            } catch (NumberFormatException e) {
                out[i] = UNKNOWN;
            }
        }
        return out;
    }
}
