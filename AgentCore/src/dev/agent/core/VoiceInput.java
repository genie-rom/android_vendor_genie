/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Where the voice session's audio comes from: 24 kHz mono PCM16 in 40 ms chunks.
 * The mic in normal use; a WAV file fetched over HTTP for the emulator, whose
 * mic delivers nothing on an Intel Mac (DebugAsk extra "wav").
 */
abstract class VoiceInput {
    static final int RATE = 24000;
    static final int CHUNK_BYTES = RATE / 25 * 2;  // 40 ms

    /** Opens the source. Returns null on success, or why it failed. */
    abstract String open();

    /** Fills buf with the next 40 ms, blocking at real-time pace. False when the source broke. */
    abstract boolean read(byte[] buf);

    abstract void close();

    static VoiceInput mic() { return new Mic(); }

    static VoiceInput wav(String url) { return new Wav(url); }

    private static final class Mic extends VoiceInput {
        private AudioRecord rec;
        private AcousticEchoCanceler aec;
        private NoiseSuppressor ns;

        @Override
        String open() {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            // VOICE_COMMUNICATION turns on the platform's echo cancellation, so the
            // user can talk over Genie without Genie hearing itself.
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(min, CHUNK_BYTES * 4));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = null;
                return "mic unavailable";
            }
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(rec.getAudioSessionId());
                if (aec != null) aec.setEnabled(true);
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(rec.getAudioSessionId());
                if (ns != null) ns.setEnabled(true);
            }
            rec.startRecording();
            return null;
        }

        @Override
        boolean read(byte[] buf) {
            int off = 0;
            while (off < buf.length) {
                int n = rec.read(buf, off, buf.length - off);
                if (n <= 0) return false;
                off += n;
            }
            return true;
        }

        @Override
        void close() {
            if (aec != null) aec.release();
            if (ns != null) ns.release();
            if (rec == null) return;
            try { rec.stop(); } catch (IllegalStateException ignored) { }
            rec.release();
        }
    }

    /** Debug: plays a WAV file into the session in real time, then silence. */
    private static final class Wav extends VoiceInput {
        private final String url;
        private byte[] pcm;
        private int pos;
        private long next;

        Wav(String url) { this.url = url; }

        @Override
        String open() {
            try {
                pcm = to24kMono(fetch(url));
            } catch (IOException e) {
                return "wav: " + e.getMessage();
            }
            next = SystemClock.uptimeMillis();
            return null;
        }

        @Override
        boolean read(byte[] buf) {
            next += 40;
            long wait = next - SystemClock.uptimeMillis();
            if (wait > 0) SystemClock.sleep(wait);
            int n = Math.max(0, Math.min(buf.length, pcm.length - pos));
            System.arraycopy(pcm, pos, buf, 0, n);
            java.util.Arrays.fill(buf, n, buf.length, (byte) 0);
            pos += n;
            return true;
        }

        @Override
        void close() {}

        private static byte[] fetch(String url) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                return out.toByteArray();
            } finally {
                c.disconnect();
            }
        }

        /** PCM16 WAV of any rate and channel count to 24 kHz mono (linear resample). */
        private static byte[] to24kMono(byte[] wav) throws IOException {
            ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
            if (wav.length < 12 || b.getInt(0) != 0x46464952 || b.getInt(8) != 0x45564157) {
                throw new IOException("not a WAV file");
            }
            int channels = 0, rate = 0, bits = 0, dataOff = -1, dataLen = 0;
            for (int p = 12; p + 8 <= wav.length; ) {
                int id = b.getInt(p), len = b.getInt(p + 4);
                if (id == 0x20746d66) {  // "fmt "
                    channels = b.getShort(p + 10);
                    rate = b.getInt(p + 12);
                    bits = b.getShort(p + 22);
                } else if (id == 0x61746164) {  // "data"
                    dataOff = p + 8;
                    dataLen = Math.min(len, wav.length - dataOff);
                    break;
                }
                p += 8 + len + (len & 1);
            }
            if (dataOff < 0 || bits != 16 || channels < 1 || rate <= 0) {
                throw new IOException("need a 16-bit PCM WAV");
            }
            int frames = dataLen / (2 * channels);
            float[] mono = new float[frames];
            for (int i = 0; i < frames; i++) {
                int sum = 0;
                for (int ch = 0; ch < channels; ch++) sum += b.getShort(dataOff + 2 * (i * channels + ch));
                mono[i] = (float) sum / channels;
            }
            int outFrames = (int) ((long) frames * RATE / rate);
            ByteBuffer out = ByteBuffer.allocate(outFrames * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < outFrames; i++) {
                double src = (double) i * rate / RATE;
                int j = (int) src;
                float f = (float) (src - j);
                float a = mono[Math.min(j, frames - 1)], c = mono[Math.min(j + 1, frames - 1)];
                out.putShort((short) Math.round(a + (c - a) * f));
            }
            return out.array();
        }
    }
}
