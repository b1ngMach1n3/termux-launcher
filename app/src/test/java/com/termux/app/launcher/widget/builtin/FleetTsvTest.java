package com.termux.app.launcher.widget.builtin;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class FleetTsvTest {
    private static final String FILE =
        "b1ngserver 0 - - - - - - - - 1796844348 59,60,- - -  \n"
        + "b1ngt3x 1 52 56 134373424 239747156 8088180 15457364 27 - 1796844348 59,60,61 46 D 30,31 56,56\n"
        + "\n"
        + "b1ngmach1n3 0 - - - - - - - - 1796794115 26,25 - -\n"
        + "b1ngn1x 1 77\n"
        + "b1ng0n3 1 48 72 1 2 3 4 32 3600 1796844348 - 100 F - -\n"
        + "oddhost 1 10 20\n";

    @Test public void anEmptyOrMissingFileHasNoHosts() {
        assertTrue(FleetTsv.parse(null).isEmpty());
        assertTrue(FleetTsv.parse("").isEmpty());
        assertTrue(FleetTsv.parse("\n  \n").isEmpty());
    }

    @Test public void anOnlineRowReadsEveryField() {
        FleetTsv.Host t3x = FleetTsv.parse(FILE).get(1);
        assertEquals("b1ngt3x", t3x.host);
        assertTrue(t3x.online);
        assertEquals(52, t3x.ramPct);
        assertEquals(56, t3x.diskPct);
        assertEquals(134373424L, t3x.diskUsedKb);
        assertEquals(239747156L, t3x.diskTotalKb);
        assertEquals(8088180L, t3x.memUsedKb);
        assertEquals(15457364L, t3x.memTotalKb);
        assertEquals(27, t3x.tempC);
        assertEquals(FleetTsv.UNKNOWN, t3x.uptimeSec);
        assertEquals(1796844348L, t3x.lastSeenSec);
        assertArrayEquals(new int[] {59, 60, 61}, t3x.ramHist);
        assertEquals(46, t3x.batteryPct);
        assertEquals('D', t3x.batteryState);
        assertArrayEquals(new int[] {30, 31}, t3x.tempHist);
        assertArrayEquals(new int[] {56, 56}, t3x.diskHist);
        assertEquals("T3X", t3x.alias());
    }

    @Test public void anOfflineRowOfDashesReadsAsUnknown() {
        FleetTsv.Host server = FleetTsv.parse(FILE).get(0);
        assertFalse(server.online);
        assertEquals(FleetTsv.UNKNOWN, server.ramPct);
        assertEquals(FleetTsv.UNKNOWN, server.tempC);
        assertEquals(FleetTsv.UNKNOWN, server.batteryPct);
        assertEquals('-', server.batteryState);
        assertEquals(1796844348L, server.lastSeenSec);
        // A sample that does not read keeps its place, as no reading.
        assertArrayEquals(new int[] {59, 60, FleetTsv.UNKNOWN}, server.ramHist);
        assertEquals(0, server.tempHist.length);
        assertEquals("S3R", server.alias());
    }

    @Test public void aShortLineFillsTheRestAsUnknown() {
        List<FleetTsv.Host> hosts = FleetTsv.parse(FILE);
        assertEquals("the blank line is skipped", 6, hosts.size());
        FleetTsv.Host n1x = hosts.get(3);
        assertEquals("b1ngn1x", n1x.host);
        assertTrue(n1x.online);
        assertEquals(77, n1x.ramPct);
        assertEquals(FleetTsv.UNKNOWN, n1x.diskPct);
        assertEquals(FleetTsv.UNKNOWN, n1x.lastSeenSec);
        assertEquals(0, n1x.ramHist.length);
        assertEquals(0, n1x.diskHist.length);
        FleetTsv.Host bare = FleetTsv.parse("b1ngserver").get(0);
        assertFalse(bare.online);
        assertEquals(FleetTsv.UNKNOWN, bare.memTotalKb);
    }

    @Test public void theServerComesFirstThenOnlineThenOfflineThenStrangers() {
        List<String> order = new ArrayList<>();
        for (FleetTsv.Host host : FleetTsv.ordered(FleetTsv.parse(FILE))) order.add(host.alias());
        assertEquals("[S3R, T3X, N1X, 0N3, M13, ODDHOST]", order.toString());
    }

    @Test public void durationsAndSizesReadAsTheTerminalWroteThem() {
        assertEquals("0m", FleetTsv.duration(-5));
        assertEquals("5m", FleetTsv.duration(300));
        assertEquals("3h12m", FleetTsv.duration(3 * 3600 + 12 * 60));
        assertEquals("1d11h", FleetTsv.duration(86400 + 11 * 3600));
        assertEquals("-", FleetTsv.gib(FleetTsv.UNKNOWN));
        assertEquals("7.6G", FleetTsv.gib(8000000));
        assertEquals("928G", FleetTsv.gib(974000000));
    }
}
