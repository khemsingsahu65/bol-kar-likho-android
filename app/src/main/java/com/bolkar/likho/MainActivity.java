package com.bolkar.likho;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import android.view.WindowManager;
import android.widget.*;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.*;

public class MainActivity extends Activity implements RecognitionListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private Model model;
    private Recognizer recognizer;
    private SpeechService service;
    private EditText link, text;
    private TextView status;
    private Button mic;
    private boolean running;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setPadding(32, 32, 32, 32);

        link = new EditText(this);
        link.setHint("PC का लिंक (QR के नीचे वाला), खाली भी छोड़ सकते हैं");
        link.setSingleLine(true);
        link.setText(getPreferences(0).getString("link", ""));
        status = new TextView(this);
        status.setTextSize(16);
        text = new EditText(this);
        text.setHint("यहाँ लिखावट आएगी");
        text.setTextSize(22);
        text.setGravity(48);
        mic = button("🎤 बोलना शुरू करें");
        mic.setOnClickListener(v -> { if (running) stop(); else start(); });
        Button copy = button("कॉपी करें");
        copy.setOnClickListener(v -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("text", text.getText()));
            status.setText("कॉपी हो गया");
        });
        Button clear = button("साफ़ करें");
        clear.setOnClickListener(v -> text.setText(""));

        Button scan = button("QR स्कैन करें");
        scan.setOnClickListener(v -> GmsBarcodeScanning.getClient(this).startScan()
            .addOnSuccessListener(code -> {
                String url = code.getRawValue();
                if (url == null || !url.startsWith("http://")) {
                    status.setText("यह PC वाला QR नहीं है");
                    return;
                }
                link.setText(url);
                getPreferences(0).edit().putString("link", url).apply();
                status.setText("PC से जुड़ने का लिंक सेव हो गया");
            })
            .addOnFailureListener(e -> status.setText("स्कैनर नहीं खुला। इंटरनेट चालू करके दोबारा दबाइए।")));

        root.addView(scan);
        root.addView(link);
        root.addView(status);
        root.addView(text, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(mic);
        root.addView(copy);
        root.addView(clear);
        setContentView(root);

        mic.setEnabled(false);
        status.setText("हिंदी मॉडल तैयार हो रहा है, थोड़ा रुकिए…");
        StorageService.unpack(this, "model-hi", "model",
            m -> { model = m; mic.setEnabled(true); status.setText("तैयार है"); },
            e -> status.setText("मॉडल नहीं खुला: " + e.getMessage()));
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(20);
        return b;
    }

    private void start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        getPreferences(0).edit().putString("link", link.getText().toString().trim()).apply();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        running = true;
        try {
            recognizer = new Recognizer(model, 16000f);
            service = new SpeechService(recognizer, 16000f);
            service.startListening(this);
            mic.setText("■ रोकें");
            status.setText("बोलिए…");
        } catch (Exception e) {
            stop();
            status.setText("माइक चालू नहीं हुआ: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) start();
    }

    private void stop() {
        running = false;
        if (service != null) { service.stop(); service.shutdown(); service = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mic.setText("🎤 बोलना शुरू करें");
        status.setText("बंद है");
    }

    private static String read(String json, String key) {
        try {
            return new JSONObject(json).optString(key);
        } catch (Exception e) {
            return "";
        }
    }

    private void add(String json) {
        String said = read(json, "text");
        if (!said.isEmpty()) {
            text.append(said + " ");
            send(said);
        }
    }

    @Override public void onResult(String json) { add(json); }
    @Override public void onFinalResult(String json) { add(json); }
    @Override public void onPartialResult(String json) {
        String said = read(json, "partial");
        if (!said.isEmpty()) status.setText("सुन रहा हूँ: " + said);
    }
    @Override public void onError(Exception e) {
        stop();
        status.setText("रुक गया: " + e.getMessage());
    }
    @Override public void onTimeout() {}

    private void send(String said) {
        String url = link.getText().toString().trim();
        if (url.isEmpty()) return;
        net.execute(() -> {
            String message;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(4000);
                c.setReadTimeout(4000);
                c.setDoOutput(true);
                byte[] body = new JSONObject().put("text", said).toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = c.getOutputStream()) { out.write(body); }
                message = c.getResponseCode() == 200 ? "PC पर भेज दिया" : "PC ने मना किया, लिंक जाँचिए";
                c.disconnect();
            } catch (Exception e) {
                message = "PC तक नहीं पहुँचा";
            }
            String shown = message;
            handler.post(() -> status.setText(shown));
        });
    }

    @Override
    protected void onStop() {
        if (running) stop();
        super.onStop();
    }
}
