package com.winlator.core;

import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the game's main thread on the device's fastest cores.
 *
 * WoW does most of its work for a frame on one thread. The scheduler can leave that thread on the slower cores while
 * the fast ones idle (seen on an Odin 3), so the frame rate differs from one start to the next. The other threads stay
 * where the scheduler puts them.
 */
public final class GameThreadPlacement {
    private static final String TAG = "GameThreadPlacement";
    /** One look per second. Signing in through the browser comes first and can take many minutes. */
    private static final int ATTEMPTS = 30 * 60;
    private static Thread watcher;

    /** Container extra: "true" when the device profile asks for this. */
    public static final String EXTRA = "mainThreadOnFastCores";

    private GameThreadPlacement() {}

    /**
     * Looks for the process running [executable] (a file name such as Wow-arm64.exe) and places its main thread.
     * Replaces an earlier watch.
     */
    public static synchronized void watch(String executable) {
        stop();
        if (executable == null || executable.isEmpty()) return;
        Thread thread = new Thread(() -> {
            try {
                long mask = fastCoreMask();
                if (mask == 0) return;
                for (int i = 0; i < ATTEMPTS; i++) {
                    Thread.sleep(1000);
                    int pid = findProcess(executable);
                    if (pid == 0) continue;
                    // The first seconds are loading, which is spread over many threads anyway.
                    Thread.sleep(5000);
                    if (!isProgram(commandLine(pid), executable)) continue; // It ended meanwhile.
                    java.lang.Process taskset = new ProcessBuilder("/system/bin/taskset", "-p", Long.toHexString(mask),
                            Integer.toString(pid)).redirectErrorStream(true).start();
                    String output = read(taskset.getInputStream()).trim();
                    int exit = taskset.waitFor();
                    Log.i(TAG, "main thread " + pid + " to cores 0x" + Long.toHexString(mask) + ", exit " + exit + (exit == 0 ? "" : ": " + output));
                    return;
                }
            } catch (InterruptedException e) {
                // The session ended before the game was found.
            } catch (Exception e) {
                Log.w(TAG, "Couldn't place the game's main thread", e);
            }
        }, "GameThreadPlacement");
        thread.setDaemon(true);
        thread.start();
        watcher = thread;
    }

    /** Ends a watch that hasn't found the game yet. */
    public static synchronized void stop() {
        if (watcher != null) watcher.interrupt();
        watcher = null;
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
            return read(in);
        }
    }

    private static String read(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = in.read(buffer)) > 0; ) out.write(buffer, 0, count);
        return out.toString("UTF-8");
    }

    /** The process's arguments, each ended by a NUL, or "" when it's gone. */
    private static String commandLine(int pid) {
        try {
            return read("/proc/" + pid + "/cmdline");
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Whether a process with this command line runs the Windows program [executable]. Wine's loader comes first and the
     * program second. Wine's start and explorer, and the sign-in helper, also have the game's path, but further back:
     * they start before the game and keep running.
     */
    static boolean isProgram(String commandLine, String executable) {
        String[] args = commandLine.split("\0", 3);
        for (int i = 0; i < Math.min(2, args.length); i++) {
            String file = args[i].substring(Math.max(args[i].lastIndexOf('/'), args[i].lastIndexOf('\\')) + 1);
            if (file.equalsIgnoreCase(executable)) return true;
        }
        return false;
    }

    private static int findProcess(String executable) {
        String[] entries = new File("/proc").list();
        if (entries == null) return 0;
        for (String entry : entries) {
            if (!Character.isDigit(entry.charAt(0))) continue;
            int pid = Integer.parseInt(entry);
            if (isProgram(commandLine(pid), executable)) return pid;
        }
        return 0;
    }
}
