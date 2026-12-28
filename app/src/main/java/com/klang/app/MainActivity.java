package com.klang.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.Spannable;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.regex.*;

public class MainActivity extends Activity {
    static final int YELLOW = Color.rgb(255, 255, 0);
    static final String TEMPLATE = "Using screenio;\n\nfclass main() {\n    print.line(\"Halo Klang!\");\n}\n";

    final Handler ui = new Handler(Looper.getMainLooper());
    final LinkedBlockingQueue<String> input = new LinkedBlockingQueue<>();
    final StringBuilder pending = new StringBuilder();
    boolean flushQueued, dirty, loading;
    Thread worker;
    Shell shell;
    File current;

    LinearLayout editorPage, terminalPage;
    EditText editor, command;
    TextView title, screen;
    ScrollView scroll;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        File home = new File(Environment.getExternalStorageDirectory(), "Klang");
        shell = new Shell(home);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(buildEditor());
        root.addView(buildTerminal());
        terminalPage.setVisibility(View.GONE);
        setContentView(root);
        hookOutput();
        restore();
        askStorage();
        print("Klang-2.10. Ketik help.\n");
    }

    // ---------- tampilan ----------
    TextView text(String s, int color, int size) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(color);
        v.setTextSize(size);
        v.setTypeface(Typeface.MONOSPACE);
        v.setPadding(20, 16, 20, 16);
        return v;
    }

    Button button(String s, Runnable action) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.BLACK);
        b.setBackgroundColor(YELLOW);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    LinearLayout bar(View... items) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(8, 8, 8, 8);
        for (View v : items) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(4, 0, 4, 0);
            row.addView(v, p);
        }
        return row;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    View buildEditor() {
        editorPage = column();
        editorPage.addView(bar(button("Baru", () -> confirmLose(this::newFile)),
                button("Buka", () -> confirmLose(() -> browse(shell.cwd))),
                button("Simpan", () -> save(null))));
        title = text("", YELLOW, 13);
        editorPage.addView(title);
        editor = new EditText(this);
        editor.setTextColor(Color.WHITE);
        editor.setBackgroundColor(Color.BLACK);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(14);
        editor.setGravity(Gravity.TOP);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setHorizontallyScrolling(true);
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                highlight(s);
                if (!loading) { dirty = true; showTitle(); }
            }
        });
        editorPage.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1));
        editorPage.addView(bar(button("COMPILE / TERMINAL", this::openTerminal)));
        return editorPage;
    }

    View buildTerminal() {
        terminalPage = column();
        terminalPage.addView(bar(button("Editor", () -> show(false)), button("Stop", this::stop)));
        screen = text("", Color.WHITE, 13);
        screen.setTextIsSelectable(true);
        scroll = new ScrollView(this);
        scroll.addView(screen);
        terminalPage.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        command = new EditText(this);
        command.setTextColor(YELLOW);
        command.setHintTextColor(Color.GRAY);
        command.setHint("ketik perintah");
        command.setTypeface(Typeface.MONOSPACE);
        command.setSingleLine(true);
        command.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        command.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        command.setOnEditorActionListener((v, id, e) -> {
            if (e == null || e.getAction() == android.view.KeyEvent.ACTION_DOWN) enter();
            return true;
        });
        terminalPage.addView(command);
        return terminalPage;
    }

    static final Pattern COLORS = Pattern.compile(
            "(\"(?:\\\\.|[^\"\\\\\\n])*\")|((?:#|//).*)|\\b(Using|fclass|while|for|if|elif|else)\\b");

    void highlight(Editable s) {
        for (ForegroundColorSpan old : s.getSpans(0, s.length(), ForegroundColorSpan.class)) s.removeSpan(old);
        if (s.length() > 20000) return;
        Matcher m = COLORS.matcher(s);
        while (m.find()) {
            int color = m.group(1) != null ? Color.rgb(255, 165, 0)
                    : m.group(2) != null ? Color.rgb(0, 140, 0) : Color.rgb(80, 150, 255);
            s.setSpan(new ForegroundColorSpan(color), m.start(), m.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    // ---------- file ----------
    void showTitle() {
        title.setText((current == null ? "(belum disimpan)" : current.getName()) + (dirty ? " *" : ""));
    }

    void setCode(String code, File file) {
        loading = true;
        editor.setText(code);
        loading = false;
        current = file;
        dirty = false;
        showTitle();
    }

    void newFile() { setCode(TEMPLATE, null); }

    void confirmLose(Runnable next) {
        if (!dirty) { next.run(); return; }
        new AlertDialog.Builder(this).setMessage("Kode belum disimpan. Buang perubahan?")
                .setPositiveButton("Buang", (d, w) -> next.run())
                .setNegativeButton("Batal", null).show();
    }

    void save(Runnable after) {
        if (current != null) { write(current, after); return; }
        EditText name = new EditText(this);
        name.setText("main.k");
        name.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Simpan di " + shell.cwd.getPath()).setView(name)
                .setPositiveButton("Simpan", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    if (!n.endsWith(".k")) n += ".k";
                    File target = shell.file(n);
                    if (!target.exists()) { write(target, after); return; }
                    new AlertDialog.Builder(this).setMessage(n + " sudah ada. Timpa?")
                            .setPositiveButton("Timpa", (d2, w2) -> write(target, after))
                            .setNegativeButton("Batal", null).show();
                }).setNegativeButton("Batal", null).show();
    }

    void write(File target, Runnable after) {
        try {
            Files.write(target.toPath(), editor.getText().toString().getBytes(StandardCharsets.UTF_8));
            current = target;
            dirty = false;
            showTitle();
            toast("Tersimpan");
            if (after != null) after.run();
        } catch (IOException e) {
            toast("Gagal menyimpan. Cek izin akses file.");
        }
    }

    void browse(File dir) {
        File[] list = dir.listFiles();
        if (list == null) { toast("Folder tidak bisa dibuka. Cek izin akses file."); return; }
        Arrays.sort(list);
        List<File> files = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (dir.getParentFile() != null) { files.add(dir.getParentFile()); names.add("../"); }
        for (File f : list) {
            if (f.isDirectory() || f.getName().endsWith(".k")) {
                files.add(f);
                names.add(f.isDirectory() ? f.getName() + "/" : f.getName());
            }
        }
        new AlertDialog.Builder(this).setTitle(dir.getPath())
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    File f = files.get(i);
                    if (f.isDirectory()) { browse(f); return; }
                    try {
                        setCode(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), f);
                        shell.cwd = f.getParentFile();
                    } catch (IOException e) { toast("Gagal membuka file"); }
                }).setNegativeButton("Batal", null).show();
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- terminal ----------
    void openTerminal() {
        if (dirty || current == null) {
            new AlertDialog.Builder(this).setMessage("Simpan dulu kodenya sebelum ke terminal.")
                    .setPositiveButton("Simpan", (d, w) -> save(() -> show(true)))
                    .setNegativeButton("Batal", null).show();
        } else show(true);
    }

    void show(boolean terminal) {
        editorPage.setVisibility(terminal ? View.GONE : View.VISIBLE);
        terminalPage.setVisibility(terminal ? View.VISIBLE : View.GONE);
        if (terminal) command.requestFocus();
    }

    boolean busy() { return worker != null && worker.isAlive(); }

    void enter() {
        String line = command.getText().toString();
        command.setText("");
        if (busy()) {
            // program sedang jalan: ketikan jadi jawaban inputln
            print(line + "\n");
            input.add(line + "\n");
            return;
        }
        print(shell.prompt() + line + "\n");
        input.clear();
        Klang.IN = new BufferedReader(queueReader());
        worker = new Thread(null, () -> {
            if (shell.exec(line.trim())) ui.post(() -> { synchronized (pending) { pending.setLength(0); } screen.setText(""); });
        }, "klang", 4 * 1024 * 1024);
        worker.start();
    }

    void stop() { if (busy()) worker.interrupt(); }

    Reader queueReader() {
        return new Reader() {
            String rest = "";
            @Override public int read(char[] buf, int off, int len) throws IOException {
                if (rest.isEmpty()) {
                    try { rest = input.take(); }
                    catch (InterruptedException e) { throw new InterruptedIOException(); }
                }
                int n = Math.min(len, rest.length());
                rest.getChars(0, n, buf, off);
                rest = rest.substring(n);
                return n;
            }
            @Override public void close() { }
        };
    }

    void hookOutput() {
        try {
            Klang.OUT = new PrintStream(new OutputStream() {
                final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                @Override public synchronized void write(int b) { bytes.write(b); }
                @Override public synchronized void flush() {
                    if (bytes.size() == 0) return;
                    print(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    bytes.reset();
                }
            }, true, "UTF-8");
        } catch (UnsupportedEncodingException e) { throw new AssertionError(e); }
    }

    // digabung per 50 ms supaya loop print tidak bikin layar macet
    void print(String s) {
        synchronized (pending) {
            pending.append(s);
            if (pending.length() > 30000) pending.delete(0, pending.length() - 30000);
            if (flushQueued) return;
            flushQueued = true;
        }
        ui.postDelayed(() -> {
            String chunk;
            synchronized (pending) {
                chunk = pending.toString();
                pending.setLength(0);
                flushQueued = false;
            }
            screen.append(chunk);
            CharSequence all = screen.getText();
            if (all.length() > 30000) screen.setText(all.subSequence(all.length() - 30000, all.length()));
            scroll.post(() -> { scroll.fullScroll(View.FOCUS_DOWN); command.requestFocus(); });
        }, 50);
    }

    // ---------- izin & keadaan ----------
    void askStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) { shell.home.mkdirs(); return; }
            new AlertDialog.Builder(this).setMessage("Klang butuh izin akses semua file.")
                    .setPositiveButton("Buka pengaturan", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Nanti", null).show();
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        } else shell.home.mkdirs();
    }

    @Override protected void onResume() {
        super.onResume();
        shell.home.mkdirs();
    }

    @Override protected void onPause() {
        super.onPause();
        getPreferences(MODE_PRIVATE).edit()
                .putString("code", editor.getText().toString())
                .putString("file", current == null ? null : current.getPath())
                .putBoolean("dirty", dirty).apply();
    }

    void restore() {
        SharedPreferences p = getPreferences(MODE_PRIVATE);
        String path = p.getString("file", null);
        setCode(p.getString("code", TEMPLATE), path == null ? null : new File(path));
        dirty = p.getBoolean("dirty", false);
        showTitle();
        if (current != null && current.getParentFile().isDirectory()) shell.cwd = current.getParentFile();
    }

    @Override public void onBackPressed() {
        if (terminalPage.getVisibility() == View.VISIBLE) show(false);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        stop();
        super.onDestroy();
    }
}
