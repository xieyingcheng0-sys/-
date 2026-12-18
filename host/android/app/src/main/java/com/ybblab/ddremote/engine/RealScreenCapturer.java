// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote.engine;

import android.content.Context;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;

/**
 * Mirrors the phone's REAL screen in the app process (no root, no shell).
 *
 * <p>An owner-authorized {@link MediaProjection} feeds a {@code VirtualDisplay} straight into the
 * same {@link H264Encoder} the virtual screen uses, so the encoded packets can reuse the existing
 * WebRTC/WebSocket transport. This is deliberately a separate object from the shell-side
 * VirtualDisplayController: the virtual screen keeps running untouched in the shell process, and
 * the host switches between the two frame sources with a mode flag.
 */
public final class RealScreenCapturer implements AutoCloseable {
    private static final String TAG = "RealScreenCapturer";

    /** Deliberately far above the shell engine's small, incrementing stream ids so the controller accepts a fresh stream. */
    public static final int STREAM_ID = 1_000_001;

    public interface PacketListener {
        void onConfig(String codec, int width, int height);
        void onPacket(long ptsUs, int flags, byte[] annexB);
        void onError(Throwable error);
    }

    private final Context context;
    private volatile PacketListener listener;
    private MediaProjection projection;
    private H264Encoder encoder;
    private VirtualDisplay virtualDisplay;
    private volatile boolean running = false;

    public RealScreenCapturer(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isRunning() { return running; }

    public void setListener(PacketListener listener) { this.listener = listener; }

    /** Starts mirroring the physical screen into the encoder's input surface. */
    public synchronized void start(MediaProjection projection, int bitrate, int fps) throws Exception {
        stop();
        this.projection = projection;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int width = dm.widthPixels;
        int height = dm.heightPixels;
        int dpi = dm.densityDpi;
        int[] aligned = H264Encoder.alignDimensions(width, height);
        final int encW = aligned[0];
        final int encH = aligned[1];
        H264Encoder enc = new H264Encoder(encW, encH, bitrate, fps, new H264Encoder.PacketListener() {
            @Override
            public void onConfig(String codecString, int w, int h) {
                PacketListener l = listener;
                if (l != null) l.onConfig(codecString, w, h);
            }

            @Override
            public void onPacket(long ptsUs, int flags, byte[] annexB) {
                PacketListener l = listener;
                if (l == null || annexB.length > 512 * 1024) return;
                l.onPacket(ptsUs, flags, annexB);
            }

            @Override
            public void onError(Throwable error) {
                Log.w(TAG, "real-screen encoder error", error);
                PacketListener l = listener;
                if (l != null) l.onError(error);
            }
        });
        Surface surface = enc.getInputSurface();
        VirtualDisplay vd = projection.createVirtualDisplay(
                "ddremote-real", width, height, dpi, 0, surface, null, null);
        if (vd == null) {
            enc.close();
            this.projection = null;
            throw new IllegalStateException("createVirtualDisplay returned null");
        }
        this.encoder = enc;
        this.virtualDisplay = vd;
        this.running = true;
        Log.i(TAG, "real screen started " + width + "x" + height + " -> " + encW + "x" + encH);
    }

    public void requestKeyFrame() {
        H264Encoder enc = encoder;
        if (enc != null) enc.requestSyncFrame();
    }

    public synchronized void stop() {
        running = false;
        VirtualDisplay vd = virtualDisplay;
        virtualDisplay = null;
        if (vd != null) { try { vd.release(); } catch (Throwable ignored) {} }
        H264Encoder enc = encoder;
        encoder = null;
        if (enc != null) { try { enc.close(); } catch (Throwable ignored) {} }
        MediaProjection p = projection;
        projection = null;
        if (p != null) { try { p.stop(); } catch (Throwable ignored) {} }
    }

    @Override
    public void close() { stop(); }
}
