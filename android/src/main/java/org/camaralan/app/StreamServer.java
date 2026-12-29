package org.camaralan.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class StreamServer {
    private final Object lock = new Object();
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(8));
    private ServerSocket listener;
    private volatile boolean active;
    private byte[] frame;
    private long sequence;
    private int rotation;
    private boolean videoEnabled = true;
    private byte[] viewer;
    private int audioRate;
    private long audioSequence;
    private final byte[][] audioRing = new byte[32][];

    void setViewer(byte[] bytes) { viewer = bytes; }
    void setRotation(int angle) { synchronized (lock) { rotation = angle; } }
    void setVideoEnabled(boolean enabled) {
        synchronized (lock) {
            videoEnabled = enabled;
            if (!enabled) frame = null;
            lock.notifyAll();
        }
    }
    void enableAudio(int rate) { synchronized (lock) { audioRate = rate; lock.notifyAll(); } }
    void publishAudio(byte[] pcm) {
        synchronized (lock) {
            if (!active || audioRate == 0) return;
            audioRing[(int)(audioSequence % audioRing.length)] = pcm;
            audioSequence++; lock.notifyAll();
        }
    }

    void start(int port) throws IOException {
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        try { listener.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), 12); }
        catch (IOException e) { listener.close(); workers.shutdownNow(); throw e; }
        active = true;
        Thread accept = new Thread(() -> {
            while (active) {
                try {
                    Socket s = listener.accept();
                    InetAddress remote = s.getInetAddress();
                    if (!(remote.isSiteLocalAddress() || remote.isLoopbackAddress() || remote.isLinkLocalAddress())) {
                        s.close(); continue;
                    }
                    clients.add(s);
                    try { workers.execute(() -> serve(s)); }
                    catch (RuntimeException e) { clients.remove(s); s.close(); }
                } catch (IOException e) { if (!active) return; }
            }
        }, "LAN HTTP");
        accept.setDaemon(true); accept.start();
    }
    int port() { return listener.getLocalPort(); }
    void publish(byte[] jpeg, int angle) {
        synchronized (lock) {
            if (!active) return;
            frame = jpeg; rotation = angle; sequence++; lock.notifyAll();
        }
    }
    void close() {
        active = false;
        try { if (listener != null) listener.close(); } catch (IOException ignored) {}
        for (Socket s : clients) try { s.close(); } catch (IOException ignored) {}
        clients.clear();
        synchronized (lock) { frame = null; lock.notifyAll(); }
        workers.shutdownNow();
    }
    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }
    private void serve(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(5000); s.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream());
            StringBuilder request = new StringBuilder();
            int b;
            while (request.length() < 8192 && (b = in.read()) != -1) {
                request.append((char)b);
                if (request.length() >= 4 && request.substring(request.length()-4).equals("\r\n\r\n")) break;
            }
            String[] parts = request.toString().split("\r\n", 2)[0].split(" ");
            if (parts.length != 3 || !parts[0].equals("GET")) { respond(out, "400 Bad Request", "Solicitud inválida"); return; }
            if (parts[1].equals("/")) {
                byte[] page = viewer;
                if (page == null) { respond(out, "503 Service Unavailable", "Visor no disponible"); return; }
                respond(out, "200 OK", new String(page, StandardCharsets.UTF_8), "text/html; charset=utf-8");
            } else if (parts[1].equals("/rotation")) {
                int angle; synchronized (lock) { angle = rotation; }
                respond(out, "200 OK", Integer.toString(angle));
            } else if (parts[1].equals("/video-info")) {
                boolean enabled; synchronized (lock) { enabled = videoEnabled; }
                respond(out, "200 OK", enabled ? "1" : "0");
            } else if (parts[1].equals("/audio-info")) {
                int rate; synchronized (lock) { rate = audioRate; }
                respond(out, "200 OK", Integer.toString(rate));
            } else if (parts[1].equals("/audio")) {
                long cursor;
                synchronized (lock) {
                    if (audioRate == 0) { respond(out, "404 Not Found", "Audio desactivado"); return; }
                    cursor = audioSequence;
                }
                write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"); out.flush();
                while (active) {
                    byte[] chunk;
                    synchronized (lock) {
                        while (active && audioRate != 0 && cursor == audioSequence) lock.wait(1000);
                        if (!active || audioRate == 0) break;
                        if (audioSequence - cursor > audioRing.length) cursor = audioSequence - audioRing.length;
                        chunk = audioRing[(int)(cursor % audioRing.length)]; cursor++;
                    }
                    if (chunk != null) { out.write(chunk); out.flush(); }
                }
            } else if (parts[1].equals("/stream") || parts[1].startsWith("/stream?")) {
                write(out, "HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
                out.flush();
                long sent = -1;
                while (active) {
                    byte[] jpeg;
                    synchronized (lock) {
                        while (active && (frame == null || sequence == sent)) lock.wait(3000);
                        if (!active) break;
                        jpeg = frame; sent = sequence;
                    }
                    write(out, "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + jpeg.length + "\r\n\r\n");
                    out.write(jpeg); write(out, "\r\n"); out.flush();
                }
            } else respond(out, "404 Not Found", "No encontrado");
        } catch (IOException | InterruptedException ignored) {
        } finally { clients.remove(socket); }
    }
    private static void respond(OutputStream out, String code, String message) throws IOException {
        respond(out, code, message, "text/plain; charset=utf-8");
    }
    private static void respond(OutputStream out, String code, String message, String type) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        write(out, "HTTP/1.1 " + code + "\r\nContent-Type: " + type + "\r\nCache-Control: no-store\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n");
        out.write(body); out.flush();
    }
}
