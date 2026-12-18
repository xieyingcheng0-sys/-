// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote.engine;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Detached supervisor daemon, loaded by app_process straight from this APK's classes.dex while running as
 * the shell user (uid 2000). It is NOT part of the app's process group, so Android reclaiming the app
 * process for Doze or a vendor battery policy does not kill it. Every 30 s it checks whether the app
 * process is alive and, if not (or every 5 minutes regardless), brings RemoteService back with
 * "am start-foreground-service". Starting a foreground service from the shell identity is exempt from
 * Android 12+'s background-FGS-start restriction, which is what makes this recovery reliable when the
 * app-side watchdog alone cannot restart the service.
 */
public final class DaemonMain {
    private static final String DEFAULT_PACKAGE = "com.ybblab.ddremote";
    private static final String START_ACTION = "com.ybblab.ddremote.START";
    private static final long CHECK_INTERVAL_MS = 30_000L;
    private static final long FORCE_REVIVE_MS = 300_000L;
    private static final long LOG_MAX_BYTES = 262_144L;
    private static final File LOG = new File("/data/local/tmp/com.ybblab.ddremote/daemon.log");

    private DaemonMain() {}

    public static void main(String[] args) {
        final String pkg = args.length > 0 && !args[0].isEmpty() ? args[0] : DEFAULT_PACKAGE;
        final String component = pkg + "/" + pkg + ".RemoteService";
        log("daemon started pkg=" + pkg);
        long lastRevive = System.currentTimeMillis();
        while (true) {
            try {
                long now = System.currentTimeMillis();
                if (!pidAlive(pkg) || now - lastRevive >= FORCE_REVIVE_MS) {
                    lastRevive = now;
                    int rc = run("am start-foreground-service --user 0 -n " + component + " -a " + START_ACTION);
                    log("revive rc=" + rc);
                }
                Thread.sleep(CHECK_INTERVAL_MS);
            } catch (InterruptedException ignored) {
                // Keep watching; a stray signal must not end the supervisor.
            } catch (Throwable t) {
                log("tick error " + t);
                sleepQuietly();
            }
        }
    }

    private static boolean pidAlive(String pkg) {
        return run("pidof " + pkg) == 0;
    }

    private static int run(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            final InputStream in = process.getInputStream();
            Thread pump = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        byte[] buffer = new byte[1024];
                        while (in.read(buffer) != -1) { /* drain */ }
                    } catch (IOException ignored) {
                    } finally {
                        try { in.close(); } catch (IOException ignored) {}
                    }
                }
            }, "daemon-output");
            pump.setDaemon(true);
            pump.start();
            return process.waitFor();
        } catch (Exception e) {
            log("run failed: " + e);
            return -1;
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static void sleepQuietly() {
        try { Thread.sleep(CHECK_INTERVAL_MS); } catch (InterruptedException ignored) {}
    }

    private static synchronized void log(String message) {
        try {
            File parent = LOG.getParentFile();
            if (parent != null) parent.mkdirs();
            if (LOG.exists() && LOG.length() > LOG_MAX_BYTES) LOG.delete();
            try (FileOutputStream out = new FileOutputStream(LOG, true)) {
                out.write((System.currentTimeMillis() + " " + message + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {}
    }
}
