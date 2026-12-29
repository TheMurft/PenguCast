package org.camaralan.app;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

final class Microphone {
    private volatile StreamServer server;
    private int rate;
    private AudioRecord recorder;
    private volatile boolean active;
    Microphone(StreamServer server) { this.server = server; }
    void setServer(StreamServer next) {
        server = next;
        if (next != null && rate != 0) next.enableAudio(rate);
    }

    @SuppressLint("MissingPermission")
    void start() {
        for (int rate : new int[]{48000, 44100, 16000}) {
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) continue;
            AudioRecord candidate = null;
            try {
                candidate = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, rate / 5 * 2));
                if (candidate.getState() != AudioRecord.STATE_INITIALIZED) { candidate.release(); continue; }
                candidate.startRecording();
                if (candidate.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    candidate.release(); continue;
                }
                recorder = candidate;
                active = true; this.rate = rate;
                StreamServer sink = server;
                if (sink != null) sink.enableAudio(rate);
                final AudioRecord current = candidate;
                Thread worker = new Thread(() -> read(current, rate), "Micrófono LAN");
                worker.setDaemon(true); worker.start();
                return;
            } catch (RuntimeException e) { if (candidate != null) candidate.release(); }
        }
        throw new IllegalStateException("No se pudo activar el micrófono");
    }
    private void read(AudioRecord current, int rate) {
        // Ten milliseconds per network packet.
        short[] samples = new short[rate / 100];
        try {
            while (active) {
                int n = current.read(samples, 0, samples.length, AudioRecord.READ_BLOCKING);
                if (n <= 0) break;
                byte[] pcm = new byte[n * 2];
                for (int i=0; i<n; i++) {
                    pcm[i*2] = (byte)samples[i]; pcm[i*2+1] = (byte)(samples[i] >> 8);
                }
                StreamServer sink = server;
                if (sink != null) sink.publishAudio(pcm);
            }
        } catch (RuntimeException ignored) {
        } finally {
            active = false;
            StreamServer sink = server;
            if (sink != null) sink.enableAudio(0);
            try { current.stop(); } catch (RuntimeException ignored) {}
            current.release();
        }
    }
    void stop() {
        active = false;
        StreamServer sink = server; server = null;
        if (sink != null) sink.enableAudio(0);
        AudioRecord current = recorder; recorder = null;
        if (current != null) try { current.stop(); } catch (RuntimeException ignored) {}
    }
}
