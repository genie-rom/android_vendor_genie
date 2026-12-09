/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Plays the Realtime API's reply audio (24 kHz mono PCM16) as it streams in.
 * flush() cuts playback for barge-in and reports how much of the current reply
 * item was heard, so the conversation can be truncated to match.
 */
final class Speaker {
    static final int RATE = 24000;

    private static final class Chunk {
        final int generation;
        final String itemId;
        final byte[] pcm;
        Chunk(int generation, String itemId, byte[] pcm) {
            this.generation = generation; this.itemId = itemId; this.pcm = pcm;
        }
    }

    /** What flush() cut short: the reply item and how many ms of it were played. */
    static final class Cut {
        final String itemId;
        final int playedMs;
        Cut(String itemId, int playedMs) { this.itemId = itemId; this.playedMs = playedMs; }
    }

    private final AudioTrack track;
    private final LinkedBlockingQueue<Chunk> queue = new LinkedBlockingQueue<>();
    private final Thread writer;
    private volatile boolean stopped;
    private volatile int generation;

    // Guarded by this: the reply item now playing and where it started in the track.
    private String itemId;
    private long itemStartFrame;
    private long framesWritten;

    Speaker() {
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        // Voice-call usage, so the platform's echo canceller hears it
                        // as the far end and the mic does not pick Genie up as the user.
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(RATE / 5 * 2, AudioTrack.getMinBufferSize(RATE,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                .build();
        track.play();
        writer = new Thread(this::writeLoop, "speaker");
        writer.start();
    }

    /** Queues reply audio for one conversation item. */
    void play(String itemId, byte[] pcm) {
        queue.add(new Chunk(generation, itemId, pcm));
    }

    /** True when nothing is queued and everything written has been played. */
    synchronized boolean idle() {
        return queue.isEmpty() && playedFrames() >= framesWritten;
    }

    /** Stops playback now (the user started talking). Returns what was cut, or null. */
    Cut flush() {
        generation++;
        queue.clear();
        synchronized (this) {
            Cut cut = null;
            long played = Math.min(playedFrames(), framesWritten);
            if (itemId != null && played < framesWritten) {
                cut = new Cut(itemId, (int) ((played - itemStartFrame) * 1000 / RATE));
            }
            track.pause();
            track.flush();
            track.play();
            itemId = null;
            itemStartFrame = framesWritten = playedFrames();
            return cut;
        }
    }

    void release() {
        stopped = true;
        writer.interrupt();
        try { writer.join(500); } catch (InterruptedException ignored) { }
        try { track.stop(); } catch (IllegalStateException ignored) { }
        track.release();
    }

    private long playedFrames() {
        return track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
    }

    private void writeLoop() {
        while (!stopped) {
            Chunk c;
            try {
                c = queue.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (c == null || c.generation != generation) continue;
            synchronized (this) {
                if (!c.itemId.equals(itemId)) {
                    itemId = c.itemId;
                    itemStartFrame = framesWritten;
                }
                framesWritten += c.pcm.length / 2;
            }
            AgentState.level(rms(c.pcm) / 3000f);  // the orb swells with Genie's voice
            int off = 0;
            while (off < c.pcm.length && !stopped && c.generation == generation) {
                int n = track.write(c.pcm, off, c.pcm.length - off);
                if (n <= 0) break;
                off += n;
            }
        }
    }

    private static float rms(byte[] pcm) {
        double sum = 0;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) {
            short s = (short) ((pcm[2 * i] & 0xFF) | (pcm[2 * i + 1] << 8));
            sum += (double) s * s;
        }
        return n == 0 ? 0f : (float) Math.sqrt(sum / n);
    }
}
