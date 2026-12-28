package id.suara.perekam;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    static final int RATE = 44100;
    final List<String> kalimat = new ArrayList<>();
    int i;
    volatile boolean merekam;
    Thread utas;
    MediaPlayer pemutar;
    TextView info, teks;
    Button rekam, putar, sebelum, lanjut, ekspor, hapus;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                getAssets().open("kalimat.txt"), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) if (!s.trim().isEmpty()) kalimat.add(s.trim());
        } catch (IOException e) { pesan("Gagal membaca kalimat"); }
        i = Math.min(getPreferences(0).getInt("i", 0), kalimat.size() - 1);

        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(40, 80, 40, 40);
        info = new TextView(this);
        teks = new TextView(this);
        teks.setTextSize(26);
        teks.setGravity(Gravity.CENTER);
        l.addView(info);
        l.addView(teks, new LinearLayout.LayoutParams(-1, 0, 1));
        rekam = tombol(l, "Rekam", v -> { if (merekam) berhenti(); else mulai(); });
        putar = tombol(l, "Dengarkan", v -> dengar());
        hapus = tombol(l, "Hapus rekaman", v -> new android.app.AlertDialog.Builder(this)
                .setMessage("Hapus rekaman kalimat ini?")
                .setPositiveButton("Hapus", (d, w) -> { diam(); berkas(i).delete(); tampil(); })
                .setNegativeButton("Batal", null)
                .show());
        lanjut = tombol(l, "Lanjut", v -> pindah(1));
        sebelum = tombol(l, "Sebelumnya", v -> pindah(-1));
        ekspor = tombol(l, "Ekspor ZIP", v -> {
            Intent in = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            in.addCategory(Intent.CATEGORY_OPENABLE);
            in.setType("application/zip");
            in.putExtra(Intent.EXTRA_TITLE, "suara.zip");
            startActivityForResult(in, 1);
        });
        setContentView(l);
        tampil();
    }

    Button tombol(LinearLayout l, String t, View.OnClickListener k) {
        Button x = new Button(this);
        x.setText(t);
        x.setOnClickListener(k);
        l.addView(x);
        return x;
    }

    File berkas(int n) { return new File(getFilesDir(), String.format(Locale.US, "%04d.wav", n + 1)); }
    void pesan(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    void tampil() {
        teks.setText(kalimat.get(i));
        info.setText((i + 1) + " / " + kalimat.size() + (berkas(i).exists() ? "  (sudah direkam)" : ""));
        rekam.setText(merekam ? "Stop" : "Rekam");
        putar.setEnabled(!merekam && berkas(i).exists());
        hapus.setEnabled(!merekam && berkas(i).exists());
        sebelum.setEnabled(!merekam && i > 0);
        lanjut.setEnabled(!merekam && i < kalimat.size() - 1);
        ekspor.setEnabled(!merekam);
    }

    void diam() { if (pemutar != null) { pemutar.release(); pemutar = null; } }

    void pindah(int d) {
        diam();
        i += d;
        getPreferences(0).edit().putInt("i", i).apply();
        tampil();
    }

    void mulai() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
            return;
        }
        diam();
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4);
        if (ar.getState() != AudioRecord.STATE_INITIALIZED) { ar.release(); pesan("Mik tidak bisa dibuka"); return; }
        merekam = true;
        final File tujuan = berkas(i);
        utas = new Thread(() -> {
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            byte[] buf = new byte[min];
            ar.startRecording();
            while (merekam) {
                int n = ar.read(buf, 0, buf.length);
                if (n < 0) break;
                pcm.write(buf, 0, n);
            }
            ar.stop();
            ar.release();
            try (FileOutputStream o = new FileOutputStream(tujuan)) {
                ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
                h.put("RIFF".getBytes()).putInt(36 + pcm.size()).put("WAVEfmt ".getBytes());
                h.putInt(16).putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2);
                h.putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(pcm.size());
                o.write(h.array());
                pcm.writeTo(o);
            } catch (IOException e) { runOnUiThread(() -> pesan("Gagal menyimpan")); }
        });
        utas.start();
        tampil();
    }

    void berhenti() {
        merekam = false;
        try { if (utas != null) utas.join(); } catch (InterruptedException ignored) { }
        tampil();
    }

    void dengar() {
        diam();
        try {
            pemutar = new MediaPlayer();
            pemutar.setDataSource(berkas(i).getPath());
            pemutar.prepare();
            pemutar.start();
        } catch (IOException e) { pesan("Gagal memutar"); }
    }

    @Override protected void onPause() { if (merekam) berhenti(); diam(); super.onPause(); }

    @Override protected void onActivityResult(int kode, int hasil, Intent data) {
        if (kode != 1 || hasil != RESULT_OK || data == null) return;
        try (ZipOutputStream z = new ZipOutputStream(getContentResolver().openOutputStream(data.getData()))) {
            StringBuilder csv = new StringBuilder();
            byte[] buf = new byte[8192];
            for (int n = 0; n < kalimat.size(); n++) {
                File f = berkas(n);
                if (!f.exists()) continue;
                z.putNextEntry(new ZipEntry("wav/" + f.getName()));
                try (FileInputStream in = new FileInputStream(f)) {
                    int k;
                    while ((k = in.read(buf)) > 0) z.write(buf, 0, k);
                }
                z.closeEntry();
                csv.append(f.getName()).append('|').append(kalimat.get(n)).append('\n');
            }
            z.putNextEntry(new ZipEntry("metadata.csv"));
            z.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            pesan("Ekspor selesai");
        } catch (IOException e) { pesan("Ekspor gagal"); }
    }
}
