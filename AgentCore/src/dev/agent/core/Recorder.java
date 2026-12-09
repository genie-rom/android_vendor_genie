/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Records one utterance from the mic: 16 kHz mono PCM, stopped by a simple
 * energy-based end-of-speech check. Returns a WAV file as bytes.
 */
final class Recorder {
    static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_MS = 100;
    private static final int CHUNK = SAMPLE_RATE * CHUNK_MS / 1000;
    private static final int CALIBRATION_CHUNKS = 3;   // first 300 ms set the noise floor
    private static final int END_SILENCE_CHUNKS = 10;  // 1 s of quiet after speech ends it
    private static final int NO_SPEECH_CHUNKS = 50;    // 5 s with no speech gives up
    private static final int MAX_CHUNKS = 150;         // 15 s hard cap
    private static final double MIN_THRESHOLD = 400;

    /** Result of one recording. wav is null when no speech was heard. */
    static final class Result {
        final byte[] wav;
        final String why;
        Result(byte[] wav, String why) { this.wav = wav; this.why = why; }
    }

    private volatile boolean cancelled;

    void cancel() { cancelled = true; }

    Result record() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuf, CHUNK * 2 * 4));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            rec.release();
            return new Result(null, "mic unavailable");
        }

        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        short[] buf = new short[CHUNK];
        double floor = 0, threshold = MIN_THRESHOLD;
        boolean speech = false;
        int quiet = 0;
        try {
            rec.startRecording();
            for (int i = 0; i < MAX_CHUNKS && !cancelled; i++) {
                int n = readFully(rec, buf);
                if (n <= 0) return new Result(null, "mic read failed");
                writeLe(pcm, buf, n);
                double rms = rms(buf, n);
                AgentState.level((float) (rms / 3000.0));  // drives the home orb

                if (i < CALIBRATION_CHUNKS) {
                    floor += rms / CALIBRATION_CHUNKS;
                    if (i == CALIBRATION_CHUNKS - 1) threshold = Math.max(floor * 2.5, MIN_THRESHOLD);
                    continue;
                }
                if (rms > threshold) {
                    speech = true;
                    quiet = 0;
                } else if (speech && ++quiet >= END_SILENCE_CHUNKS) {
                    break;
                }
                if (!speech && i >= NO_SPEECH_CHUNKS) return new Result(null, "no speech heard");
            }
        } finally {
            try { rec.stop(); } catch (IllegalStateException ignored) { }
            rec.release();
        }
        if (cancelled) return new Result(null, "cancelled");
        if (!speech) return new Result(null, "no speech heard");
        return new Result(wav(pcm.toByteArray()), null);
    }

    private static int readFully(AudioRecord rec, short[] buf) {
        int off = 0;
        while (off < buf.length) {
            int n = rec.read(buf, off, buf.length - off);
            if (n <= 0) return off == 0 ? n : off;
            off += n;
        }
        return off;
    }

    private static double rms(short[] buf, int n) {
        double sum = 0;
        for (int i = 0; i < n; i++) sum += (double) buf[i] * buf[i];
        return Math.sqrt(sum / n);
    }

    private static void writeLe(ByteArrayOutputStream out, short[] buf, int n) {
        for (int i = 0; i < n; i++) {
            out.write(buf[i] & 0xff);
            out.write((buf[i] >> 8) & 0xff);
        }
    }

    private static byte[] wav(byte[] pcm) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(pcm.length).put(pcm);
        return b.array();
    }
}
