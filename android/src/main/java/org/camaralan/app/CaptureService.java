package org.camaralan.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Range;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

public class CaptureService extends Service {
    static final String CAMERA = "camera", STOP = "stop";
    static final String PORT = "port", ID = "id", WIDTH = "width", HEIGHT = "height";
    static final String MIC = "mic";
    static final String VIDEO = "video";
    interface Listener {
        void onPreview(Bitmap bitmap);
        void onFps(int fps);
        void onStateChanged();
    }
    final class LocalBinder extends Binder { CaptureService service() { return CaptureService.this; } }
    private final LocalBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler capture;
    private volatile Listener listener;
    private volatile StreamServer server;
    private Microphone microphone;
    private String source = "", message = "Detenida", requestedId;
    private int requestedW, requestedH, port;
    private long generation, lastPreview;
    private long fpsStart;
    private int fpsCount;
    private final AtomicBoolean previewPending = new AtomicBoolean(false);
    private volatile long visibleGeneration;
    private volatile int userRotation, lastCameraAngle;
    private volatile byte[] frontChroma, backChroma;
    private int openRetries;
    // Camera objects are owned by the capture thread.
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader cameraReader;
    private CameraCharacteristics activeCharacteristics;
    private volatile boolean activeFront;
    private long nextCameraFrame;
    private final ByteArrayOutputStream jpegBuffer = new ByteArrayOutputStream();
    @Override public void onCreate() {
        super.onCreate();
        userRotation = getSharedPreferences("settings", MODE_PRIVATE).getInt("rotation", 0);
        frontChroma = chromaTable(getSharedPreferences("settings", MODE_PRIVATE).getInt("saturationFront", 120));
        backChroma = chromaTable(getSharedPreferences("settings", MODE_PRIVATE).getInt("saturationBack", 100));
        thread = new HandlerThread("Captura LAN");
        thread.start(); capture = new Handler(thread.getLooper());
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("stream", "Transmisión", NotificationManager.IMPORTANCE_LOW));
    }
    @Override public IBinder onBind(Intent intent) { return binder; }
    void listen(Listener value) { listener = value; }
    boolean streaming() { return server != null; }
    String source() { return source; }
    int port() { return port; }
    private static byte[] chromaTable(int percent) {
        byte[] table = new byte[256];
        for (int i=0; i<256; i++) {
            int value = Math.round(128 + (i-128) * percent / 100f);
            table[i] = (byte)Math.max(0, Math.min(255, value));
        }
        return table;
    }
    void setSaturation(boolean front, int percent) {
        percent = Math.max(50, Math.min(180, percent));
        if (front) frontChroma = chromaTable(percent); else backChroma = chromaTable(percent);
        getSharedPreferences("settings", MODE_PRIVATE).edit()
                .putInt(front ? "saturationFront" : "saturationBack", percent).apply();
    }
    void setTuning(boolean front, int exposureThirds, int whiteBalance) {
        String suffix = front ? "Front" : "Back";
        getSharedPreferences("settings", MODE_PRIVATE).edit()
                .putInt("exposure" + suffix, Math.max(-6, Math.min(6, exposureThirds)))
                .putInt("awb" + suffix, whiteBalance).apply();
        if (capture != null) capture.post(this::refreshRequest);
    }
    void setUserRotation(int angle) {
        if (angle != 0 && angle != 90 && angle != 180 && angle != 270) return;
        userRotation = angle;
        getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("rotation", angle).apply();
        StreamServer s = server;
        if (s != null && CAMERA.equals(source)) s.setRotation((lastCameraAngle + angle) % 360);
    }
    String message() { return message; }
    private void changed(String text) {
        message = text;
        Listener l = listener;
        if (l != null) l.onStateChanged();
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        String action = intent.getAction();
        if (STOP.equals(action)) { stopStreaming(); stopSelf(); return START_NOT_STICKY; }
        if (streaming()) return START_NOT_STICKY;
        boolean mic = intent.getBooleanExtra(MIC, false);
        try {
            if (!CAMERA.equals(action)) throw new IllegalArgumentException("Fuente inválida");
            int requestedPort = intent.getIntExtra(PORT, 8080);
            if (requestedPort < 1 || requestedPort > 65535) throw new IllegalArgumentException("Puerto inválido");
            foreground(mic, intent.getBooleanExtra(VIDEO, true));
            StreamServer next = new StreamServer();
            next.setViewer(readViewer());
            next.start(requestedPort);
            server = next; port = requestedPort; source = CAMERA;
            if (mic) {
                if (microphone == null) { microphone = new Microphone(next); microphone.start(); }
                else microphone.setServer(next);
            } else if (microphone != null) {
                microphone.stop(); microphone = null;
            }
            String id = intent.getStringExtra(ID);
            int w = intent.getIntExtra(WIDTH, 640), h = intent.getIntExtra(HEIGHT, 480);
            boolean video = intent.getBooleanExtra(VIDEO, true);
            next.setVideoEnabled(video);
            if (video) {
                if (id == null) throw new IllegalArgumentException("Cámara inválida");
                previewCamera(id, new Size(w, h));
            } else cameraOff();
            changed("En directo");
        } catch (Exception e) {
            stopStreaming();
            changed("No se pudo iniciar. Comprueba el puerto y los permisos. " + e.getMessage());
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    private byte[] readViewer() throws IOException {
        try (InputStream in = getResources().openRawResource(R.raw.viewer)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] block = new byte[8192]; int n;
            while ((n = in.read(block)) != -1) out.write(block, 0, n);
            return out.toByteArray();
        }
    }
    private void foreground(boolean mic, boolean video) {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent activity = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, CaptureService.class).setAction(STOP);
        PendingIntent stopAction = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String detail = video ? "Cámara activa" : "";
        if (mic) detail += (detail.isEmpty() ? "" : " · ") + "Micrófono activo";
        Notification n = new Notification.Builder(this, "stream")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("PenguCast")
                .setContentText(detail.isEmpty() ? "Transmisión activa" : "Transmisión activa · " + detail)
                .setContentIntent(activity).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Detener", stopAction).build()).build();
        if (Build.VERSION.SDK_INT >= 30) {
            int type = video ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA : 0;
            if (mic) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            startForeground(41, n, type);
        } else startForeground(41, n);
    }
    void stopStreaming() {
        if (microphone != null) {
            if (listener != null) microphone.setServer(null);
            else { microphone.stop(); microphone = null; }
        }
        StreamServer old = server; server = null;
        if (old != null) old.close();
        source = "";
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        changed("Detenida");
    }
    void previewCamera(String id, Size size) {
        if (streaming() && CAMERA.equals(source) && requestedId == null) {
            try { foreground(micEnabled(), true); }
            catch (RuntimeException e) { changed("No se pudo activar la cámara."); return; }
        }
        if (server != null && CAMERA.equals(source)) server.setVideoEnabled(true);
        if (id.equals(requestedId) && requestedW == size.getWidth() && requestedH == size.getHeight()) return;
        requestedId = id; requestedW = size.getWidth(); requestedH = size.getHeight();
        final long gen = ++generation; visibleGeneration = gen;
        capture.post(() -> {
            closeCamera();
            if (gen != visibleGeneration) return;
            openRetries = 0;
            openCamera(id, size, gen);
        });
    }
    void clearCamera() {
        requestedId = null;
        visibleGeneration = ++generation;
        capture.post(this::closeCamera);
    }
    void cameraOff() {
        clearCamera();
        StreamServer s = server;
        if (s != null && CAMERA.equals(source)) {
            s.setVideoEnabled(false);
            try { foreground(micEnabled(), false); } catch (RuntimeException ignored) {}
        }
    }
    boolean micEnabled() { return microphone != null; }
    boolean cameraEnabled() { return requestedId != null; }
    boolean setMicEnabled(boolean enabled) {
        if (enabled == (microphone != null)) return true;
        try {
            if (enabled) {
                if (streaming()) foreground(true, cameraEnabled());
                Microphone next = new Microphone(server);
                next.start(); microphone = next;
            } else {
                microphone.stop(); microphone = null;
                if (streaming()) foreground(false, cameraEnabled());
            }
            return true;
        } catch (RuntimeException e) {
            if (streaming()) try { foreground(false, cameraEnabled()); } catch (RuntimeException ignored) {}
            changed("No se pudo activar el micrófono.");
            return false;
        }
    }
    private void closeCamera() {
        activeCharacteristics = null;
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (cameraReader != null) { cameraReader.close(); cameraReader = null; }
    }
    private void cameraFailure(long gen, String text) {
        capture.post(() -> { if (gen == visibleGeneration) closeCamera(); });
        main.post(() -> {
            if (gen != visibleGeneration) return;
            requestedId = null;
            if (streaming() && CAMERA.equals(source)) {
                server.setVideoEnabled(false);
                try { foreground(micEnabled(), false); } catch (RuntimeException ignored) {}
            }
            changed(text);
        });
    }
    private void retryCamera(String id, Size size, long gen, String error) {
        if (gen != visibleGeneration) return;
        if (openRetries++ >= 6) { cameraFailure(gen, error); return; }
        closeCamera();
        capture.postDelayed(() -> { if (gen == visibleGeneration) openCamera(id, size, gen); }, 200);
    }
    @SuppressWarnings("MissingPermission")
    private void openCamera(String id, Size size, long gen) {
        try {
            lastPreview = 0; fpsStart = 0; fpsCount = 0;
            nextCameraFrame = 0;
            CameraManager manager = getSystemService(CameraManager.class);
            CameraCharacteristics c = manager.getCameraCharacteristics(id);
            Integer sensor = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            boolean front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
            // The YUV buffer is not mirrored. Rotate it using the sensor's
            // clockwise orientation for the app's fixed portrait display.
            int angle = sensor == null ? (front ? 270 : 90) : sensor;
            final int rotation = angle;
            cameraReader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
            cameraReader.setOnImageAvailableListener(r -> cameraImage(r, gen, rotation, front), capture);
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    if (gen != visibleGeneration || cameraReader == null) { d.close(); return; }
                    camera = d;
                    try {
                        CameraCaptureSession.StateCallback callback = new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession s) {
                                if (gen != visibleGeneration) { s.close(); return; }
                                session = s;
                                try {
                                    activeCharacteristics = c; activeFront = front;
                                    applyRequest();
                                } catch (Exception e) {
                                    cameraFailure(gen, "No se pudo iniciar la cámara.");
                                }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession s) {
                                s.close();
                                cameraFailure(gen, "Resolución no disponible.");
                            }
                        };
                        d.createCaptureSession(Collections.singletonList(cameraReader.getSurface()), callback, capture);
                    } catch (Exception e) {
                        cameraFailure(gen, "No se pudo configurar la cámara.");
                    }
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); cameraFailure(gen, "Cámara desconectada."); }
                @Override public void onError(CameraDevice d, int error) {
                    d.close();
                    if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE)
                        retryCamera(id, size, gen, "La cámara está ocupada.");
                    else cameraFailure(gen, "Error de cámara: " + error);
                }
            }, capture);
        } catch (CameraAccessException e) {
            if (e.getReason() == CameraAccessException.CAMERA_IN_USE || e.getReason() == CameraAccessException.MAX_CAMERAS_IN_USE)
                retryCamera(id, size, gen, "La cámara está ocupada.");
            else cameraFailure(gen, "No se pudo abrir la cámara: " + e.getMessage());
        } catch (Exception e) { cameraFailure(gen, "No se pudo abrir la cámara: " + e.getMessage()); }
    }
    private static boolean contains(int[] values, int target) {
        if (values != null) for (int v : values) if (v == target) return true;
        return false;
    }
    private void refreshRequest() {
        try { applyRequest(); } catch (Exception ignored) {}
    }
    private void applyRequest() throws CameraAccessException {
        if (camera == null || session == null || cameraReader == null || activeCharacteristics == null) return;
        CameraCharacteristics c = activeCharacteristics;
        String suffix = activeFront ? "Front" : "Back";
        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        int ev = prefs.getInt("exposure" + suffix, activeFront ? 2 : 0);
        int awb = prefs.getInt("awb" + suffix, CaptureRequest.CONTROL_AWB_MODE_AUTO);
        CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        req.addTarget(cameraReader.getSurface());
        // Prefer a normal, variable frame-rate range for automatic exposure.
        Range<Integer> range = normalFps(c);
        if (range != null) req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range);
        configureColor(req, c, awb);
        if (contains(c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES), CaptureRequest.CONTROL_AE_MODE_ON)) {
            req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            if (Boolean.TRUE.equals(c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE)))
                req.set(CaptureRequest.CONTROL_AE_LOCK, false);
            Range<Integer> limits = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            android.util.Rational step = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            if (limits != null && step != null && step.floatValue() > 0) {
                int index = Math.round((ev / 3f) / step.floatValue());
                req.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, limits.clamp(index));
            }
            Integer regions = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
            Rect sensor = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            if (regions != null && regions > 0 && sensor != null) {
                int w = sensor.width() / 2, h = sensor.height() / 2;
                Rect center = new Rect(sensor.centerX()-w/2, sensor.centerY()-h/2,
                        sensor.centerX()+w/2, sensor.centerY()+h/2);
                req.set(CaptureRequest.CONTROL_AE_REGIONS, new android.hardware.camera2.params.MeteringRectangle[]{
                        new android.hardware.camera2.params.MeteringRectangle(center, 1000)});
            }
        }
        session.setRepeatingRequest(req.build(), null, capture);
    }
    private static Range<Integer> normalFps(CameraCharacteristics c) {
        Range<Integer>[] ranges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> best = null;
        if (ranges != null) for (Range<Integer> r : ranges) {
            if (r.getUpper() > 30) continue;
            if (best == null || r.getUpper() > best.getUpper() ||
                    (r.getUpper().equals(best.getUpper()) && r.getLower() < best.getLower())) best = r;
        }
        return best;
    }
    private static void configureColor(CaptureRequest.Builder req, CameraCharacteristics c, int awb) {
        try {
            if (contains(c.get(CameraCharacteristics.CONTROL_AVAILABLE_MODES), CaptureRequest.CONTROL_MODE_AUTO))
                req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            if (contains(c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES), awb))
                req.set(CaptureRequest.CONTROL_AWB_MODE, awb);
            if (Boolean.TRUE.equals(c.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE)))
                req.set(CaptureRequest.CONTROL_AWB_LOCK, false);
            if (c.getAvailableCaptureRequestKeys().contains(CaptureRequest.COLOR_CORRECTION_MODE))
                req.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_FAST);
        } catch (IllegalArgumentException ignored) {}
    }
    private void cameraImage(ImageReader r, long gen, int angle, boolean front) {
        Image image = null;
        try {
            image = r.acquireLatestImage();
            if (image == null || gen != visibleGeneration) return;
            int w = image.getWidth(), h = image.getHeight();
            if (!cameraFrameDue()) return;
            byte[] nv21 = new byte[w*h*3/2];
            Image.Plane[] p = image.getPlanes();
            copyPlane(p[0], w, h, nv21, 0, 1);
            copyPlane(p[2], w/2, h/2, nv21, w*h, 2);
            copyPlane(p[1], w/2, h/2, nv21, w*h+1, 2);
            byte[] chroma = front ? frontChroma : backChroma;
            for (int i=w*h; i<nv21.length; i++) nv21[i] = chroma[nv21[i] & 255];
            jpegBuffer.reset();
            new YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0,0,w,h), 75, jpegBuffer);
            deliver(jpegBuffer.toByteArray(), angle, true);
        } catch (Exception ignored) {} finally { if (image != null) image.close(); }
    }
    private boolean cameraFrameDue() {
        long now = android.os.SystemClock.elapsedRealtimeNanos();
        long period = 1_000_000_000L / 30;
        if (nextCameraFrame != 0 && now + 700_000L < nextCameraFrame) return false;
        if (nextCameraFrame == 0 || now > nextCameraFrame + period * 2) nextCameraFrame = now;
        nextCameraFrame += period;
        return true;
    }
    private static void copyPlane(Image.Plane p, int w, int h, byte[] dst, int offset, int step) {
        ByteBuffer b = p.getBuffer();
        int base = b.position(), row = p.getRowStride(), pixel = p.getPixelStride();
        byte[] line = pixel == 1 && step == 1 ? null : new byte[(w-1)*pixel+1];
        for (int y=0; y<h; y++) {
            b.position(base + y*row);
            if (line == null) b.get(dst, offset+y*w, w);
            else {
                b.get(line);
                for (int x=0; x<w; x++) dst[offset + (y*w+x)*step] = line[x*pixel];
            }
        }
    }
    private void deliver(byte[] jpeg, int angle, boolean preview) {
        if (preview) {
            lastCameraAngle = angle;
            angle = (angle + userRotation) % 360;
        }
        StreamServer s = server;
        if (s != null) s.publish(jpeg, angle);
        long now = android.os.SystemClock.elapsedRealtime();
        if (preview) {
            if (fpsStart == 0) fpsStart = now;
            fpsCount++;
            if (now - fpsStart >= 1000) {
                int fps = (int)Math.round(fpsCount * 1000.0 / (now - fpsStart));
                fpsStart = now; fpsCount = 0;
                main.post(() -> { Listener l = listener; if (l != null) l.onFps(fps); });
            }
        }
        if (preview && listener != null && now - lastPreview >= 33 && previewPending.compareAndSet(false, true)) {
            lastPreview = now;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 960)
                options.inSampleSize *= 2;
            Bitmap raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
            if (raw == null) { previewPending.set(false); return; }
            Matrix matrix = new Matrix(); matrix.postRotate(angle);
            Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), matrix, true);
            main.post(() -> {
                try { Listener l = listener; if (l != null) l.onPreview(rotated); }
                finally { previewPending.set(false); }
            });
        }
    }
    String cameraId() { return requestedId; }
    int cameraWidth() { return requestedW; }
    int cameraHeight() { return requestedH; }

    @Override public void onDestroy() {
        listener = null;
        if (microphone != null) { microphone.stop(); microphone = null; }
        StreamServer old = server; server = null;
        if (old != null) old.close();
        visibleGeneration = ++generation;
        if (capture != null) capture.post(this::closeCamera);
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}
