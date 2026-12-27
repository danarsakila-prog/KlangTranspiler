package com.danar.kdroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.JsPromptResult;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String TRANSPILER_URL =
            "https://raw.githubusercontent.com/danarsakila-prog/KlangTranspiler/main/transpiler/transpiler.js";
    private static final String SAMPLE =
            "using screenio;\nusing variable;\n\n# fungsi\nfn banner() {\n    textout!(\"Selamat datang di KDroid\") nl;\n}\n\n"
            + "banner();\nstr username = null;\ntextout!(\"Enter your username: \");\nichar(username);\n"
            + "textout!(\"Halo \" + username) nl;\n";

    private CodeEditor editor;
    private TextView output;
    private Button runButton, downloadButton;
    private WebView engine;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Typeface font = Typeface.MONOSPACE;
        try {
            font = Typeface.createFromAsset(getAssets(), "JetBrainsMono-Regular.ttf");
        } catch (RuntimeException ignored) { }

        LinearLayout root = column(0xFF1E1F22);

        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(0xFF1F1512);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(12);
        bar.setPadding(pad, dp(6), dp(6), dp(6));
        TextView title = new TextView(this);
        title.setText("KDroid");
        title.setTextSize(20);
        title.setTextColor(0xFFF0DFDA);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        downloadButton = button("\u2B07 Transpiler", v -> download());
        runButton = button("\u25B6 Run", v -> runCode());
        bar.addView(downloadButton);
        bar.addView(runButton);
        root.addView(bar);

        editor = new CodeEditor(this);
        editor.setTypeface(font);
        editor.setText(getPreferences(MODE_PRIVATE).getString("code", SAMPLE));
        root.addView(editor, new LinearLayout.LayoutParams(-1, 0, 3));

        output = new TextView(this);
        output.setTypeface(font);
        output.setTextColor(0xFFD4D4D4);
        output.setTextIsSelectable(true);
        output.setPadding(pad, pad, pad, pad);
        output.setText("Output muncul di sini.");
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF151113);
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        engine = new WebView(this);
        engine.getSettings().setJavaScriptEnabled(true);
        engine.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String value, JsPromptResult result) {
                askInput(message, result);
                return true;
            }
        });
        root.addView(engine, new LinearLayout.LayoutParams(1, 1));
        setContentView(root);
    }

    @Override
    protected void onPause() {
        super.onPause();
        getPreferences(MODE_PRIVATE).edit().putString("code", editor.getText().toString()).apply();
    }

    private File transpilerFile() {
        return new File(getFilesDir(), "transpiler.js");
    }

    /** Unduh atau perbarui transpiler dari GitHub. */
    private void download() {
        downloadButton.setEnabled(false);
        output.setText("Mengunduh transpiler...");
        new Thread(() -> {
            String message;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(TRANSPILER_URL).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(15000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                byte[] data = readAll(c.getInputStream());
                File temp = new File(getFilesDir(), "transpiler.tmp");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(data);
                }
                if (!temp.renameTo(transpilerFile())) throw new IOException("gagal menyimpan");
                message = "Transpiler siap. Tekan Run.";
            } catch (IOException e) {
                message = "Gagal mengunduh transpiler: " + e.getMessage();
            }
            final String result = message;
            runOnUiThread(() -> {
                output.setText(result);
                downloadButton.setEnabled(true);
            });
        }).start();
    }

    private void runCode() {
        if (!transpilerFile().exists()) {
            Toast.makeText(this, "Unduh transpiler dulu", Toast.LENGTH_LONG).show();
            output.setText("Transpiler belum ada. Tekan tombol Transpiler di atas.");
            return;
        }
        String transpiler;
        try {
            transpiler = new String(readAll(new FileInputStream(transpilerFile())), "UTF-8");
        } catch (IOException e) {
            output.setText("Gagal membaca transpiler: " + e.getMessage());
            return;
        }
        runButton.setEnabled(false);
        output.setText("Menjalankan...");
        String script = transpiler + "\n;KTranspiler.run(" + JSONObject.quote(editor.getText().toString())
                + ", 'main.k', function (q) { return prompt(q); });";
        engine.evaluateJavascript(script, value -> {
            runButton.setEnabled(true);
            try {
                Object result = new JSONTokener(value).nextValue();
                output.setText(result instanceof String ? (String) result
                        : "Transpiler rusak. Unduh ulang.");
            } catch (Exception e) {
                output.setText("Gagal menjalankan: " + e.getMessage());
            }
        });
    }

    private void askInput(String message, JsPromptResult result) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(message.isEmpty() ? "Input" : message)
                .setView(field)
                .setPositiveButton("OK", (d, w) -> result.confirm(field.getText().toString()))
                .setNegativeButton("Batal", (d, w) -> result.cancel())
                .setOnCancelListener(d -> result.cancel())
                .show();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = stream.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private LinearLayout column(int color) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(color);
        return layout;
    }

    private Button button(String text, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(action);
        return b;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
