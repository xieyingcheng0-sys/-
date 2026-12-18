// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.util.Log
import com.ybblab.ddremote.engine.RealScreenCapturer

/**
 * Owner-facing entry point for the real-screen source. It must be an Activity because Android only
 * hands out a MediaProjection from a system consent dialog started with startActivityForResult.
 *
 * <p>The user (phone owner) taps "real screen" in the controller; the host opens this activity, the
 * system asks the owner once to allow capture, and on approval we start [RealScreenCapturer] and
 * tell the running session to switch its video source.
 */
class RealScreenPermissionActivity : Activity() {
    companion object {
        private const val TAG = "RealScreenPerm"
        private const val REQUEST_CAPTURE = 7311
        private const val EXTRA_SWITCH_TO_REAL = "switch_to_real"
        private const val BIT_RATE = 4_000_000
        private const val FPS = 30

        fun launch(context: Context, switchToReal: Boolean) {
            val intent = Intent(context, RealScreenPermissionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_SWITCH_TO_REAL, switchToReal)
            context.startActivity(intent)
        }
    }

    private val app get() = application as RemoteApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The consent dialog must be launched from an activity, not from the background service.
        val manager = getSystemService(MediaProjectionManager::class.java)
        @Suppress("Deprecation")
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    val manager = getSystemService(MediaProjectionManager::class.java)
                    val projection = manager.getMediaProjection(resultCode, data)
                    // Now that an active MediaProjection token exists, promote the running daemon's
                    // foreground service to the mediaProjection type BEFORE createVirtualDisplay().
                    // Android 14 requires this order; declaring it earlier crashes the daemon at boot.
                    RemoteService.promoteForMediaProjection()
                    app.realScreenCapturer.start(projection, BIT_RATE, FPS)
                    Log.i(TAG, "real screen capture authorized and started")
                    app.onRealScreenReady()
                } catch (error: Exception) {
                    Log.w(TAG, "could not start real screen capture", error)
                    app.reportRealScreenError(error.message.orEmpty())
                }
            } else {
                Log.i(TAG, "real screen capture consent denied")
                app.reportRealScreenError("denied")
            }
        }
        finish()
    }
}
