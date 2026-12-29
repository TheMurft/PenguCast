package org.camaralan.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.widget.Button;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class AppUpdater {
    private static final String BASE = "https://raw.githubusercontent.com/TheMurft/PenguCast/main/";
    private final Activity activity;
    private final TextView label;
    private final Button button;
    private volatile boolean busy, ready, closed;
    private boolean awaitingPermission;
    private String current = "1.0.0";

    AppUpdater(Activity activity, TextView label, Button button) {
        this.activity = activity; this.label = label; this.button = button;
        try { current = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) {}
        button.setOnClickListener(v -> { if (ready) install(); else check(); });
    }
    void close() { closed = true; }
    private void display(String message, String action, boolean enabled) {
        activity.runOnUiThread(() -> {
            if (closed || activity.isFinishing()) return;
            label.setText(message); button.setText(action); button.setEnabled(enabled);
        });
    }
    private static HttpURLConnection open(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(BASE + path).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        c.setUseCaches(false); c.setInstanceFollowRedirects(false);
        if (c.getResponseCode() != 200) { c.disconnect(); throw new java.io.IOException("HTTP"); }
        return c;
    }
    private static int[] version(String s) {
        if (s == null || !s.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) throw new IllegalArgumentException("Versión inválida");
        String[] parts = s.split("\\.");
        return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
    }
    private static boolean newer(String a, String b) {
        int[] x = version(a), y = version(b);
        for (int i=0;i<3;i++) if (x[i] != y[i]) return x[i] > y[i];
        return false;
    }
    void check() {
        if (busy || closed) return;
        busy = true; ready = false;
        display("Versión " + current + " · Buscando actualizaciones…", "Buscando…", false);
        new Thread(() -> {
            File temp = null;
            try {
                HttpURLConnection c = open("PenguCast-android-version.json?t=" + System.currentTimeMillis());
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[1024]; int n;
                    while ((n=in.read(buf)) != -1) {
                        if (bytes.size()+n > 8192) throw new java.io.IOException("Manifiesto grande");
                        bytes.write(buf,0,n);
                    }
                } finally { c.disconnect(); }
                JSONObject json = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                String latest = json.getString("PenguCast-android-version");
                if (!newer(latest,current)) { display("Versión " + current + " · Actualizada", "Buscar", true); return; }
                String expected = json.getString("sha256").toLowerCase(java.util.Locale.ROOT);
                if (!expected.matches("[0-9a-f]{64}")) throw new java.io.IOException("SHA inválido");
                display("Descargando " + latest + "…", "Descargando…", false);
                File file = UpdateProvider.file(activity);
                if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) throw new java.io.IOException("Carpeta");
                temp = File.createTempFile("update-", ".apk", file.getParentFile());
                c = open("releases/PenguCast.apk?sha=" + expected);
                MessageDigest digest = MessageDigest.getInstance("SHA-256"); long total = 0;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n=in.read(buf)) != -1) {
                        total += n; if (total > 32L*1024*1024) throw new java.io.IOException("Archivo grande");
                        digest.update(buf,0,n); out.write(buf,0,n);
                    }
                } finally { c.disconnect(); }
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT,"%02x",b & 255));
                if (!expected.equals(hex.toString())) throw new java.io.IOException("SHA incorrecto");
                PackageInfo pkg = activity.getPackageManager().getPackageArchiveInfo(temp.getAbsolutePath(), 0);
                if (pkg == null || !activity.getPackageName().equals(pkg.packageName) ||
                        !latest.equals(pkg.versionName) || !newer(pkg.versionName,current))
                    throw new java.io.IOException("APK inválida");
                if (!temp.renameTo(file)) throw new java.io.IOException("No se pudo guardar");
                temp = null; ready = true;
                display("Versión " + latest + " · Descargada", "Actualizar", true);
            } catch (Exception e) {
                Log.w("PenguCastUpdater", "No se pudo buscar la actualización", e);
                display("Versión " + current + " · Sin conexión de actualización", "Reintentar", true);
            } finally {
                if (temp != null) temp.delete();
                busy = false;
            }
        }, "PenguCast updater").start();
    }
    private void install() {
        if (!ready || closed || !UpdateProvider.file(activity).isFile()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                awaitingPermission = true;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(UpdateProvider.URI, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
        } catch (Exception e) {
            awaitingPermission = false;
            display("No se pudo abrir el instalador", "Reintentar", true);
        }
    }
    void resume() {
        if (awaitingPermission) {
            awaitingPermission = false;
            if (Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls()) install();
        }
    }
}
