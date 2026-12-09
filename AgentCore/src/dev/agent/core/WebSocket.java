/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Minimal RFC 6455 WebSocket client over TLS (wss:// only), for the Realtime API.
 * Text frames only; the platform has no public WebSocket client and AgentCore
 * takes no extra libraries. Callbacks run on the reader thread.
 */
final class WebSocket {
    interface Listener {
        void onText(String text);
        /** Called once, when the connection ends for any reason. */
        void onClosed(String why);
    }

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int MAX_MESSAGE = 16 << 20;

    private final SSLSocket socket;
    private final InputStream in;
    private final OutputStream out;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final AtomicBoolean closed = new AtomicBoolean();

    private WebSocket(SSLSocket socket, InputStream in, OutputStream out, Listener listener) {
        this.socket = socket;
        this.in = in;
        this.out = out;
        this.listener = listener;
    }

    /** Connects and completes the upgrade, then starts the reader thread. */
    static WebSocket connect(String url, Map<String, String> headers, Listener listener)
            throws IOException {
        URI uri = URI.create(url);
        if (!"wss".equals(uri.getScheme())) throw new IOException("only wss:// is supported");
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 443;

        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, host, port, true);
        try {
            s.setSoTimeout(CONNECT_TIMEOUT_MS);
            s.startHandshake();
            // SSLSocket checks the chain but not the name; do what HTTPS does.
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                throw new IOException("TLS certificate does not match " + host);
            }
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = new BufferedOutputStream(s.getOutputStream());

            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
            String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            StringBuilder req = new StringBuilder()
                    .append("GET ").append(path).append(" HTTP/1.1\r\n")
                    .append("Host: ").append(host).append("\r\n")
                    .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    .append("Sec-WebSocket-Version: 13\r\n");
            for (Map.Entry<String, String> h : headers.entrySet()) {
                req.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
            }
            out.write(req.append("\r\n").toString().getBytes(StandardCharsets.UTF_8));
            out.flush();

            String status = readLine(in);
            String accept = null;
            int length = 0;
            for (String line; !(line = readLine(in)).isEmpty(); ) {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim();
                String value = line.substring(colon + 1).trim();
                if (name.equalsIgnoreCase("Sec-WebSocket-Accept")) accept = value;
                if (name.equalsIgnoreCase("Content-Length")) {
                    try { length = Integer.parseInt(value); } catch (NumberFormatException ignored) { }
                }
            }
            if (!status.contains(" 101 ")) {
                byte[] body = new byte[Math.min(length, 4096)];
                int n = 0;
                while (n < body.length) {
                    int r = in.read(body, n, body.length - n);
                    if (r < 0) break;
                    n += r;
                }
                throw new IOException(status + (n > 0 ? ": " + new String(body, 0, n, StandardCharsets.UTF_8) : ""));
            }
            String expected = Base64.encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + GUID).getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            if (!expected.equals(accept)) throw new IOException("bad Sec-WebSocket-Accept");

            s.setSoTimeout(0);
            WebSocket ws = new WebSocket(s, in, out, listener);
            new Thread(ws::readLoop, "websocket-reader").start();
            return ws;
        } catch (IOException e) {
            s.close();
            throw e;
        } catch (Exception e) {
            s.close();
            throw new IOException(e);
        }
    }

    void sendText(String text) throws IOException {
        send(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Sends a close frame and shuts the socket. Safe to call more than once, and
     * from any thread: the network work runs on its own thread, since the main
     * thread may not touch the network.
     */
    void close() {
        if (closed.get()) return;
        new Thread(() -> {
            try { send(0x8, new byte[] {0x03, (byte) 0xE8}); } catch (IOException ignored) { }
            finish("closed by us");
        }, "websocket-close").start();
    }

    private synchronized void send(int opcode, byte[] payload) throws IOException {
        if (closed.get()) throw new IOException("socket closed");
        int n = payload.length;
        out.write(0x80 | opcode);
        if (n < 126) {
            out.write(0x80 | n);
        } else if (n < 65536) {
            out.write(0x80 | 126);
            out.write(n >>> 8);
            out.write(n);
        } else {
            out.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) out.write(i >= 4 ? 0 : n >>> (8 * i));
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        out.write(mask);
        byte[] masked = new byte[n];
        for (int i = 0; i < n; i++) masked[i] = (byte) (payload[i] ^ mask[i & 3]);
        out.write(masked);
        out.flush();
    }

    private void readLoop() {
        String why = "connection lost";
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        boolean binary = false;
        try {
            while (!closed.get()) {
                int b0 = readByte(), b1 = readByte();
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = (readByte() << 8) | readByte();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
                }
                if (len > MAX_MESSAGE) throw new IOException("frame too large: " + len);
                byte[] mask = null;
                if ((b1 & 0x80) != 0) {
                    mask = new byte[4];
                    readFully(mask);
                }
                byte[] payload = new byte[(int) len];
                readFully(payload);
                if (mask != null) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

                switch (opcode) {
                    case 0x0: case 0x1: case 0x2:
                        if (opcode != 0x0) binary = opcode == 0x2;
                        if (binary) break;  // the Realtime API sends text only
                        message.write(payload);
                        if (message.size() > MAX_MESSAGE) throw new IOException("message too large");
                        if (fin) {
                            String text = message.toString(StandardCharsets.UTF_8.name());
                            message.reset();
                            listener.onText(text);
                        }
                        break;
                    case 0x8:
                        int code = payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 1005;
                        String reason = payload.length > 2
                                ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8) : "";
                        why = "closed by server (" + code + (reason.isEmpty() ? "" : ": " + reason) + ")";
                        try { send(0x8, payload.length >= 2 ? new byte[] {payload[0], payload[1]} : new byte[0]); }
                        catch (IOException ignored) { }
                        return;
                    case 0x9:
                        send(0xA, payload);
                        break;
                    default:
                        break;  // pong, or reserved
                }
            }
        } catch (IOException e) {
            if (!closed.get()) why = "connection lost: " + e.getMessage();
        } finally {
            finish(why);
        }
    }

    private void finish(String why) {
        if (!closed.compareAndSet(false, true)) return;
        try { socket.close(); } catch (IOException ignored) { }
        listener.onClosed(why);
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("end of stream");
        return b;
    }

    private void readFully(byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException("end of stream");
            off += n;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0) throw new EOFException("connection closed during handshake");
            if (b != '\r') line.write(b);
            if (line.size() > 8192) throw new IOException("header line too long");
        }
        return line.toString(StandardCharsets.UTF_8.name());
    }
}
