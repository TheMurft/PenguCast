package org.camaralan.app;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.os.Bundle;
import android.os.IBinder;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements CaptureService.Listener {
    private static final int CAMERA_PERMISSION = 1, MIC_PERMISSION = 3, NOTIFICATION_PERMISSION = 4;
    private static final int BG = 0xff313338, PANEL = 0xff2b2d31, DEEP = 0xff1e1f22,
            BORDER = 0xff404249, TEXT = 0xfff2f3f5, MUTED = 0xffb5bac1, ACCENT = 0xff5865f2;
    private static final String[] SOURCES = {"Cámara trasera", "Cámara frontal"};
    private static final String[] ROTATIONS = {"Original · 0°", "Horizontal · 90°", "Invertida · 180°", "Horizontal · 270°"};
    private Spinner source, resolution, orientation;
    private Spinner whiteBalance;
    private LinearLayout tuningPanel;
    private SeekBar exposure;
    private TextView exposureLabel;
    private final List<Integer> whiteBalanceModes = new ArrayList<>();
    private TextView orientationLabel, saturationLabel;
    private SeekBar saturation;
    private EditText portField;
    private ImageView preview;
    private Switch cameraSwitch, micSwitch;
    private TextView status, address;
    private Button toggle;
    private AppUpdater updater;
    private CaptureService service;
    private SharedPreferences prefs;
    private final List<Size> sizes = new ArrayList<>();
    private String cameraId;
    private boolean rebuilding, askedCamera, cameraOn, micOn, updatingControls, pendingStart;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }
    private TextView label(String value, int size) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size);
        v.setTextColor(MUTED); v.setPadding(0, dp(7), 0, dp(7)); return v;
    }
    private ArrayAdapter<String> darkAdapter(List<String> items) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View convert, ViewGroup parent) {
                TextView v = new TextView(MainActivity.this);
                v.setText(getItem(position) + "   ▾"); v.setTextColor(TEXT); v.setTextSize(16);
                v.setGravity(Gravity.CENTER_VERTICAL); v.setMinHeight(dp(48));
                v.setPadding(dp(14), 0, dp(14), 0); return v;
            }
            @Override public View getDropDownView(int position, View convert, ViewGroup parent) {
                TextView v = new TextView(MainActivity.this);
                v.setText(getItem(position)); v.setTextColor(TEXT); v.setTextSize(16);
                v.setBackgroundColor(PANEL); v.setGravity(Gravity.CENTER_VERTICAL);
                v.setMinHeight(dp(46)); v.setPadding(dp(14), 0, dp(14), 0); return v;
            }
        };
    }
    private void styleSpinner(Spinner s) {
        s.setBackground(shape(DEEP, 8, BORDER));
        s.setPopupBackgroundDrawable(shape(PANEL, 8, BORDER));
        s.setPadding(0, 0, 0, 0);
    }
    private void styleButton(boolean live) {
        toggle.setBackgroundTintList(null);
        toggle.setBackground(shape(live ? 0xffda373c : ACCENT, 8, 0));
        toggle.setTextColor(0xffffffff);
        toggle.setAllCaps(false);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        askedCamera = state != null && state.getBoolean("asked");
        pendingStart = state != null && state.getBoolean("pendingStart");
        cameraOn = prefs.getBoolean("cameraOn", true);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(18), dp(20), dp(24));
        scroll.setBackgroundColor(BG); scroll.addView(root);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(shape(PANEL, 14, BORDER));
        header.setPadding(dp(12), dp(10), dp(12), dp(10));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo); logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setContentDescription("Logo de Cámara LAN");
        header.addView(logo, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout titles = new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = label("PenguCast", 25);
        title.setTextColor(TEXT); title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); title.setPadding(0,0,0,0);
        titles.addView(title);
        TextView subtitle = label("Transmisión local", 14); subtitle.setPadding(0,dp(3),0,0);
        titles.addView(subtitle); header.addView(titles);
        root.addView(header);
        TextView updateLabel = label("Buscando actualizaciones…", 14);
        root.addView(updateLabel);
        Button updateButton = new Button(this);
        updateButton.setAllCaps(false);
        updateButton.setTextColor(TEXT);
        updateButton.setBackground(shape(PANEL, 8, BORDER));
        root.addView(updateButton, new LinearLayout.LayoutParams(-1, dp(42)));
        updater = new AppUpdater(this, updateLabel, updateButton);
        updater.check();
        root.addView(label("Vista previa", 16));
        preview = new ImageView(this);
        preview.setBackground(shape(DEEP, 12, BORDER)); preview.setClipToOutline(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("Vista previa de la cámara");
        root.addView(preview, new LinearLayout.LayoutParams(-1, dp(230)));
        cameraSwitch = new Switch(this); cameraSwitch.setText("Cámara activa"); cameraSwitch.setTextColor(TEXT);
        cameraSwitch.setMinHeight(dp(44)); cameraSwitch.setChecked(cameraOn); root.addView(cameraSwitch);
        micSwitch = new Switch(this); micSwitch.setText("Micrófono activo"); micSwitch.setTextColor(TEXT);
        micSwitch.setMinHeight(dp(44)); root.addView(micSwitch);
        root.addView(label("Fuente", 16));
        source = new Spinner(this); styleSpinner(source); root.addView(source);
        source.setAdapter(darkAdapter(Arrays.asList(SOURCES)));
        source.setSelection(prefs.getInt("source", 0) == 1 ? 1 : 0);
        root.addView(label("Resolución de cámara", 16));
        resolution = new Spinner(this); styleSpinner(resolution); root.addView(resolution);
        orientationLabel = label("Rotación de la cámara", 16); root.addView(orientationLabel);
        orientation = new Spinner(this); styleSpinner(orientation); root.addView(orientation);
        orientation.setAdapter(darkAdapter(Arrays.asList(ROTATIONS)));
        orientation.setSelection(prefs.getInt("rotation", 0) / 90);
        tuningPanel = new LinearLayout(this); tuningPanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(tuningPanel);
        exposureLabel = label("Exposición", 16); tuningPanel.addView(exposureLabel);
        exposure = new SeekBar(this); exposure.setMax(12); tuningPanel.addView(exposure);
        exposure.setContentDescription("Compensación de exposición");
        tuningPanel.addView(label("Balance de blancos", 16));
        whiteBalance = new Spinner(this); styleSpinner(whiteBalance); tuningPanel.addView(whiteBalance);
        exposure.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                exposureLabel.setText(String.format(Locale.US, "Exposición · %+.1f EV", (progress - 6) / 3f));
                if (fromUser) saveTuning();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        AdapterView.OnItemSelectedListener tuningListener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { if (!rebuilding) saveTuning(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        };
        whiteBalance.setOnItemSelectedListener(tuningListener);
        saturationLabel = label("Saturación", 16); root.addView(saturationLabel);
        saturation = new SeekBar(this); saturation.setMax(130); root.addView(saturation);
        saturation.setContentDescription("Saturación de la cámara");
        saturation.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int percent = progress + 50;
                saturationLabel.setText("Saturación · " + percent + "%");
                if (!fromUser) return;
                boolean front = source.getSelectedItemPosition() == 1;
                prefs.edit().putInt(front ? "saturationFront" : "saturationBack", percent).apply();
                if (service != null) service.setSaturation(front, percent);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        root.addView(label("Puerto", 16));
        portField = new EditText(this);
        portField.setSingleLine(true); portField.setInputType(InputType.TYPE_CLASS_NUMBER);
        portField.setTextColor(TEXT); portField.setHintTextColor(MUTED);
        portField.setBackground(shape(DEEP, 8, BORDER));
        portField.setPadding(dp(14), 0, dp(14), 0); portField.setMinHeight(dp(48));
        portField.setText(prefs.getString("port", "8080"));
        portField.setSelectAllOnFocus(true); root.addView(portField);
        toggle = new Button(this); toggle.setText("Iniciar transmisión");
        styleButton(false);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(50));
        buttonParams.topMargin = dp(16); root.addView(toggle, buttonParams);
        status = label("Detenida", 15); root.addView(status);
        address = label("", 17); address.setTextIsSelectable(true); root.addView(address);
        setContentView(scroll);
        source.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                boolean liveCamera = service != null && service.streaming() && CaptureService.CAMERA.equals(service.source());
                if (!rebuilding && (!isStreaming() || (liveCamera && pos < 2))) {
                    prefs.edit().putInt("source", pos).apply();
                    rebuildSizes(0, 0);
                    updatePreview(true);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        orientation.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                int angle = pos * 90;
                prefs.edit().putInt("rotation", angle).apply();
                if (service != null) service.setUserRotation(angle);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        resolution.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (!rebuilding && !sizes.isEmpty() && pos < sizes.size()) {
                    Size s = sizes.get(pos);
                    prefs.edit().putInt("w" + source.getSelectedItemPosition(), s.getWidth())
                            .putInt("h" + source.getSelectedItemPosition(), s.getHeight()).apply();
                    updatePreview(false);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        portField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                if (parsePort() > 0) prefs.edit().putString("port", s.toString()).apply();
            }
        });
        toggle.setOnClickListener(v -> toggleStream());
        cameraSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingControls) return;
            cameraOn = checked; prefs.edit().putBoolean("cameraOn", checked).apply();
            if (!checked) {
                if (service != null) service.cameraOff();
                preview.setImageDrawable(null);
            } else updatePreview(true);
            refresh();
        });
        micSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updatingControls) return;
            if (checked && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION); return;
            }
            setMic(checked);
        });
        rebuildSizes(0, 0);
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out); out.putBoolean("asked", askedCamera);
        out.putBoolean("pendingStart", pendingStart);
    }
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((CaptureService.LocalBinder)binder).service();
            service.listen(MainActivity.this);
            service.setSaturation(true, prefs.getInt("saturationFront", 120));
            service.setSaturation(false, prefs.getInt("saturationBack", 100));
            micOn = service.micEnabled();
            if (service.streaming()) {
                rebuilding = true;
                int which = cameraFacing(service.cameraId());
                source.setSelection(which);
                cameraOn = service.cameraEnabled();
                rebuildSizes(service.cameraWidth(), service.cameraHeight());
                rebuilding = false;
            } else { rebuildSizes(0, 0); updatePreview(true); }
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName name) { service = null; refresh(); }
    };
    @Override protected void onStart() {
        super.onStart();
        bindService(new Intent(this, CaptureService.class), connection, Context.BIND_AUTO_CREATE);
    }
    @Override protected void onStop() {
        if (service != null) {
            service.listen(null);
            if (!service.streaming()) { service.clearCamera(); service.setMicEnabled(false); micOn = false; }
        }
        unbindService(connection); service = null;
        preview.setImageDrawable(null);
        super.onStop();
    }
    private int cameraFacing(String id) {
        if (id == null) return 0;
        try {
            Integer facing = getSystemService(CameraManager.class).getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING);
            return facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT ? 1 : 0;
        } catch (Exception e) { return 0; }
    }
    private boolean isStreaming() { return service != null && service.streaming(); }
    private void syncTuning(int which) {
        String suffix = which == 1 ? "Front" : "Back";
        int ev = prefs.getInt("exposure" + suffix, which == 1 ? 2 : 0);
        exposure.setProgress(Math.max(0, Math.min(12, ev + 6)));
        exposureLabel.setText(String.format(Locale.US, "Exposición · %+.1f EV", ev / 3f));
        int saved = prefs.getInt("awb" + suffix, CaptureRequest.CONTROL_AWB_MODE_AUTO);
        whiteBalanceModes.clear();
        int[] supported = null;
        try {
            if (cameraId != null) supported = getSystemService(CameraManager.class)
                    .getCameraCharacteristics(cameraId).get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        } catch (Exception ignored) {}
        int[] modes = {CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
                CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT};
        String[] names = {"Automático", "Luz de día", "Nublado", "Fluorescente", "Incandescente"};
        List<String> choices = new ArrayList<>();
        for (int i=0; i<modes.length; i++) {
            boolean available = supported == null && i == 0;
            if (supported != null) for (int m : supported) if (m == modes[i]) available = true;
            if (available) { whiteBalanceModes.add(modes[i]); choices.add(names[i]); }
        }
        if (choices.isEmpty()) { choices.add("Automático"); whiteBalanceModes.add(CaptureRequest.CONTROL_AWB_MODE_AUTO); }
        whiteBalance.setAdapter(darkAdapter(choices));
        whiteBalance.setSelection(Math.max(0, whiteBalanceModes.indexOf(saved)));
    }
    private void saveTuning() {
        int which = source.getSelectedItemPosition();
        if (rebuilding || exposure == null || whiteBalanceModes.isEmpty()) return;
        int pos = whiteBalance.getSelectedItemPosition();
        if (pos < 0 || pos >= whiteBalanceModes.size()) return;
        int ev = exposure.getProgress() - 6;
        int awb = whiteBalanceModes.get(pos);
        String suffix = which == 1 ? "Front" : "Back";
        if (prefs.getInt("exposure" + suffix, which == 1 ? 2 : 0) == ev &&
                prefs.getInt("awb" + suffix, CaptureRequest.CONTROL_AWB_MODE_AUTO) == awb) return;
        prefs.edit().putInt("exposure" + suffix, ev).putInt("awb" + suffix, awb).apply();
        if (service != null) service.setTuning(which == 1, ev, awb);
    }
    private void rebuildSizes(int preferredW, int preferredH) {
        boolean old = rebuilding; rebuilding = true;
        sizes.clear(); cameraId = null;
        int which = source.getSelectedItemPosition();
        try {
                CameraManager cm = getSystemService(CameraManager.class);
                int facing = which == 1 ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
                for (String id : cm.getCameraIdList()) {
                    CameraCharacteristics c = cm.getCameraCharacteristics(id);
                    Integer f = c.get(CameraCharacteristics.LENS_FACING);
                    if (f != null && f == facing) {
                        cameraId = id;
                        android.hardware.camera2.params.StreamConfigurationMap map =
                                c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        Size[] options = map.getOutputSizes(ImageFormat.YUV_420_888);
                        if (options != null) sizes.addAll(Arrays.asList(options));
                        break;
                    }
                }
                Collections.sort(sizes, (a,b) -> Long.compare((long)a.getWidth()*a.getHeight(), (long)b.getWidth()*b.getHeight()));
        } catch (Exception ignored) {}
        List<String> names = new ArrayList<>();
        for (Size s : sizes) names.add(s.getWidth() + " × " + s.getHeight());
        if (names.isEmpty()) names.add("Cámara no disponible");
        resolution.setAdapter(darkAdapter(names));
        int w = preferredW > 0 ? preferredW : prefs.getInt("w" + which, 640);
        int h = preferredH > 0 ? preferredH : prefs.getInt("h" + which, 480);
        int best = 0; double score = Double.MAX_VALUE;
        for (int i=0; i<sizes.size(); i++) {
            Size s = sizes.get(i);
            double cost = Math.abs(Math.log((double)s.getWidth()/w)) + Math.abs(Math.log((double)s.getHeight()/h));
            if (cost < score) { score = cost; best = i; }
        }
        resolution.setSelection(best);
        resolution.setEnabled(!sizes.isEmpty() && (service == null || !service.streaming()));
        int percent = prefs.getInt(which == 1 ? "saturationFront" : "saturationBack", which == 1 ? 120 : 100);
        saturation.setProgress(percent - 50);
        saturationLabel.setText("Saturación · " + percent + "%");
        syncTuning(which);
        rebuilding = old;
    }
    private void updatePreview(boolean mayAsk) {
        if (service == null) return;
        if (!cameraOn) { service.cameraOff(); preview.setImageDrawable(null); return; }
        if (cameraId == null || sizes.isEmpty()) {
            service.clearCamera(); preview.setImageDrawable(null); return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            service.clearCamera();
            status.setText("Se necesita permiso de cámara para la vista previa.");
            if (mayAsk && !askedCamera) {
                askedCamera = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            }
            return;
        }
        int pos = resolution.getSelectedItemPosition();
        if (pos >= 0 && pos < sizes.size()) service.previewCamera(cameraId, sizes.get(pos));
    }
    private int parsePort() {
        try {
            int p = Integer.parseInt(portField.getText().toString());
            return p >= 1 && p <= 65535 ? p : 0;
        } catch (NumberFormatException e) { return 0; }
    }
    private void toggleStream() {
        if (service != null && service.streaming()) {
            service.stopStreaming(); updatePreview(false); refresh(); return;
        }
        int p = parsePort();
        if (p == 0) { portField.setError("Elige un puerto entre 1 y 65535"); return; }
        if (!cameraOn && !micOn) {
            status.setText("Activa la cámara o el micrófono para transmitir."); return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply();
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION); return;
        }
        if (cameraOn && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askedCamera = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION); return;
        }
        int i = resolution.getSelectedItemPosition();
        if (cameraOn && (cameraId == null || i < 0 || i >= sizes.size())) { status.setText("Cámara no disponible."); return; }
        Size s = cameraOn ? sizes.get(i) : new Size(640, 480);
        Intent intent = new Intent(this, CaptureService.class).setAction(CaptureService.CAMERA)
                .putExtra(CaptureService.PORT, p).putExtra(CaptureService.ID, cameraId)
                .putExtra(CaptureService.MIC, micOn).putExtra(CaptureService.VIDEO, cameraOn)
                .putExtra(CaptureService.WIDTH, s.getWidth()).putExtra(CaptureService.HEIGHT, s.getHeight());
        startCapture(intent);
    }
    private void startCapture(Intent intent) {
        try { startForegroundService(intent); }
        catch (Exception e) { status.setText("No se pudo iniciar: " + e.getMessage()); }
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MIC_PERMISSION) {
            setMic(results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED); return;
        }
        if (code == NOTIFICATION_PERMISSION) {
            if (pendingStart) { pendingStart = false; toggleStream(); } return;
        }
        if (code == CAMERA_PERMISSION && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            updatePreview(false); status.setText("Vista previa activa");
        } else if (code == CAMERA_PERMISSION) {
            cameraOn = false; prefs.edit().putBoolean("cameraOn", false).apply();
            refresh(); status.setText("Permiso de cámara denegado.");
        }
    }
    private void setMic(boolean enabled) {
        micOn = enabled && service != null && service.setMicEnabled(true);
        if (!enabled && service != null) service.setMicEnabled(false);
        updatingControls = true; micSwitch.setChecked(micOn); updatingControls = false;
        refresh();
    }
    private String localIp() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("eth")) return a.getHostAddress();
                    if (a.isSiteLocalAddress()) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) { return null; }
    }
    private void refresh() {
        boolean live = service != null && service.streaming();
        source.setEnabled(true); portField.setEnabled(!live);
        resolution.setEnabled(!live && !sizes.isEmpty());
        toggle.setText(live ? "Detener transmisión" : "Iniciar transmisión");
        styleButton(live);
        updatingControls = true;
        cameraSwitch.setChecked(cameraOn); micSwitch.setChecked(micOn);
        updatingControls = false;
        if (service != null) status.setText(service.message());
        if (!live && micOn && (service == null || "Detenida".equals(service.message())))
            status.setText("Sin transmisión · micrófono activo");
        String ip = live ? localIp() : null;
        address.setText(live ? (ip == null ? "Conéctate a una red local." : "http://" + ip + ":" + service.port() + "/") : "");
    }
    @Override public void onPreview(Bitmap bitmap) {
        if (cameraOn) preview.setImageBitmap(bitmap);
    }
    @Override protected void onResume() {
        super.onResume();
        if (updater != null) updater.resume();
    }
    @Override protected void onDestroy() {
        if (updater != null) updater.close();
        super.onDestroy();
    }
    @Override public void onFps(int fps) {
        if (cameraOn && service != null)
            status.setText((service.streaming() ? "En directo" : "Vista previa") + " · " + fps + " FPS");
    }
    @Override public void onStateChanged() {
        if (service != null) micOn = service.micEnabled();
        refresh();
        if (service != null && !service.streaming() && "Detenida".equals(service.message())) updatePreview(false);
    }
}
