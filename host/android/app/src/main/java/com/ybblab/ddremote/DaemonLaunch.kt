// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

/**
 * Starts a supervisor daemon that lives outside the app's process group, under the shell identity.
 *
 * Uses the exact same mechanism as [EngineLaunch]: the APK itself is the CLASSPATH, so app_process loads
 * [com.ybblab.ddremote.engine.DaemonMain] from the APK's classes.dex; setsid detaches it from the shell
 * that launched it, and a small sh loop restarts it if it ever exits. No extra DEX or native build step.
 */
object DaemonLaunch {
    const val DIRECTORY = EngineLaunch.DIRECTORY
    const val PROCESS_NAME = "ddremote_daemon"
    private const val MAIN_CLASS = "com.ybblab.ddremote.engine.DaemonMain"
    private const val LOG = "$DIRECTORY/daemon.log"
    private const val RESTART_DELAY_SECONDS = 5
    private const val LOG_ROTATE_BYTES = 262_144

    fun startCommand(ownApk: String, pkg: String): String {
        val supervisor = "while :; do " +
            "app_process /system/bin --nice-name=$PROCESS_NAME $MAIN_CLASS $pkg; " +
            "rc=\$?; echo \"\$(date +%s) supervisor: daemon exited rc=\$rc\"; " +
            "sleep $RESTART_DELAY_SECONDS; " +
            "done"
        return buildString {
            // One daemon only. When it is already there the command exits immediately, so calling this
            // from the watchdog or a boot receiver is cheap.
            append("[ -n \"\$(pidof $PROCESS_NAME)\" ] && exit 0; ")
            append("export CLASSPATH=${EngineLaunch.quote(ownApk)}; ")
            append("umask 077; mkdir -p $DIRECTORY && chmod 700 $DIRECTORY || exit 1; ")
            append("[ \"\$(wc -c <$LOG 2>/dev/null || echo 0)\" -gt $LOG_ROTATE_BYTES ] && mv -f $LOG $LOG.1; ")
            append("(setsid sh -c ${EngineLaunch.quote(supervisor)} </dev/null >>$LOG 2>&1 &); ")
            append("i=0; while [ \$i -lt 30 ] && ! pidof $PROCESS_NAME >/dev/null; do sleep 0.1; i=\$((i+1)); done")
        }
    }
}
