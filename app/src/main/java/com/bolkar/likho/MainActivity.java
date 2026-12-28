package com.bolkar.likho;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.speech.*;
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
    private final Runnable listen = this::listen;
    private SpeechRecognizer recognizer;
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
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.setText("फ़ोन में आवाज़ पहचानने की सेवा नहीं मिली। Google ऐप चालू कीजिए।");
            return;
        }
        getPreferences(0).edit().putString("link", link.getText().toString().trim()).apply();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        running = true;
        mic.setText("■ रोकें");
        listen();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) start();
    }

    private void listen() {
        if (!running) return;
        if (recognizer != null) recognizer.destroy();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        recognizer.startListening(i);
    }

    private void again(int delay) {
        handler.removeCallbacks(listen);
        if (running) handler.postDelayed(listen, delay);
    }

    private void stop() {
        running = false;
        handler.removeCallbacks(listen);
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mic.setText("🎤 बोलना शुरू करें");
        status.setText("बंद है");
    }

    private static String first(Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return list == null || list.isEmpty() ? "" : list.get(0);
    }

    @Override
    public void onResults(Bundle results) {
        String said = first(results);
        if (!said.isEmpty()) {
            text.append(said + " ");
            send(said);
        }
        again(100);
    }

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

    @Override public void onPartialResults(Bundle b) { status.setText("सुन रहा हूँ: " + first(b)); }
    @Override public void onReadyForSpeech(Bundle b) { status.setText("बोलिए…"); }
    @Override
    public void onError(int error) {
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            stop();
            status.setText("माइक की अनुमति दीजिए");
            return;
        }
        if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            status.setText("दोबारा जोड़ रहा हूँ (error " + error + ")");
        again(500);
    }
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float v) {}
    @Override public void onBufferReceived(byte[] b) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onEvent(int type, Bundle b) {}

    @Override
    protected void onStop() {
        if (running) stop();
        super.onStop();
    }
}
