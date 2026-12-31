package com.winlator.core;

import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Keeps the game's main thread on the device's fastest cores.
 *
 * WoW does most of its work for a frame on one thread. The scheduler can leave that thread on the slower cores while
 * the fast ones idle (seen on an Odin 3), so the frame rate differs from one start to the next. The other threads stay
 * where the scheduler puts them.
 */
public final class GameThreadPlacement {
    private static final String TAG = "GameThreadPlacement";
    private static final int ATTEMPTS = 120;

    /** Container extra: "true" when the device profile asks for this. */
    public static final String EXTRA = "mainThreadOnFastCores";

    private GameThreadPlacement() {}

    /** Looks for the process running [executable] (a file name such as Wow-arm64.exe) and places its main thread. */
    public static void watch(String executable) {
        final String name = executable.toLowerCase(Locale.ROOT);
        Thread thread = new Thread(() -> {
            try {
                long mask = fastCoreMask();
                if (mask == 0) return;
                for (int i = 0; i < ATTEMPTS; i++) {
                    Thread.sleep(1000);
                    int pid = findProcess(name);
                    if (pid == 0) continue;
                    // The first seconds are loading, which is spread over many threads anyway.
                    Thread.sleep(5000);
                    java.lang.Process taskset = new ProcessBuilder("/system/bin/taskset", "-p", Long.toHexString(mask),
                            Integer.toString(pid)).redirectErrorStream(true).start();
                    Log.i(TAG, "main thread " + pid + " to cores 0x" + Long.toHexString(mask) + ", exit " + taskset.waitFor());
                    return;
                }
            } catch (Exception e) {
                Log.w(TAG, "Couldn't place the game's main thread", e);
            }
        }, "GameThreadPlacement");
        thread.setDaemon(true);
        thread.start();
    }

    /** The cores with the highest top speed, or 0 when all are the same or it can't be read. */
    static long fastCoreMask() {
        List<Long> speeds = new ArrayList<>();
        for (int cpu = 0; cpu < Runtime.getRuntime().availableProcessors(); cpu++) {
            try {
                speeds.add(Long.parseLong(read("/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/cpuinfo_max_freq").trim()));
            } catch (Exception e) {
                return 0;
            }
        }
        return fastCoreMask(speeds);
    }

    static long fastCoreMask(List<Long> speeds) {
        long top = 0, mask = 0;
        for (long speed : speeds) top = Math.max(top, speed);
        for (int cpu = 0; cpu < speeds.size(); cpu++) if (speeds.get(cpu) == top) mask |= 1L << cpu;
        // A single prime core also runs other work: give the scheduler no choice only when there are at least two.
        return Long.bitCount(mask) >= 2 && Long.bitCount(mask) < speeds.size() ? mask : 0;
    }

    /** Files in /proc and /sys report a size of 0 or a page, so they are read until they end. */
    private static String read(String path) throws java.io.IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) > 0; ) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }

    private static int findProcess(String name) {
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return 0;
        for (File entry : entries) {
            if (!Character.isDigit(entry.getName().charAt(0))) continue;
            String command;
            try {
                command = read(entry.getPath() + "/cmdline").toLowerCase(Locale.ROOT);
            } catch (Exception e) {
                continue; // The process ended meanwhile.
            }
            // The sign-in helper has the game's path among its arguments.
            if (command.contains(name) && !command.contains("wow-session")) return Integer.parseInt(entry.getName());
        }
        return 0;
    }
}
