package dev.droiddisasm.script;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import dev.droiddisasm.MainActivity;
import dev.droiddisasm.R;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** The Python screen: editor, Run/Stop, examples, file open and save. */
public final class ScriptPanel implements ScriptHost.Listener {

    private static final String[] EXAMPLES = {
            "overview", "strings", "bool_functions", "auto_rename", "patch"
    };
    private static final int[] EXAMPLE_LABELS = {
            R.string.example_overview, R.string.example_strings,
            R.string.example_bool, R.string.example_rename,
            R.string.example_patch
    };
    private static final int MAX_SCRIPT = 1024 * 1024;
    private static final int MAX_OUTPUT = 120_000;

    private final MainActivity activity;
    private final View panel;
    private final EditText code;
    private final TextView output;
    private final TextView state;
    private final ScrollView scroll;

    private final SpannableStringBuilder buffer = new SpannableStringBuilder();
    private final java.util.List<int[]> errorSpans = new java.util.ArrayList<>();
    private boolean flushPosted;

    private ScriptHost host;
    private Thread thread;
    private volatile boolean running;

    private ActivityResultLauncher<String[]> openScript;
    private ActivityResultLauncher<String> saveScript;

    public ScriptPanel(MainActivity activity) {
        this.activity = activity;
        this.panel = activity.findViewById(R.id.script);
        this.code = activity.findViewById(R.id.script_code);
        this.output = activity.findViewById(R.id.script_output);
        this.state = activity.findViewById(R.id.script_state);
        this.scroll = activity.findViewById(R.id.script_output_scroll);

        openScript = activity.registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onScriptPicked);
        saveScript = activity.registerForActivityResult(
                new ActivityResultContracts.CreateDocument("text/x-python"),
                this::onSaveTarget);

        panel.findViewById(R.id.script_close).setOnClickListener(v -> close());
        panel.findViewById(R.id.script_run).setOnClickListener(v -> runOrStop());
        panel.findViewById(R.id.script_examples).setOnClickListener(v -> showExamples());
        panel.findViewById(R.id.script_open).setOnClickListener(v -> openFile());
        panel.findViewById(R.id.script_save).setOnClickListener(v -> saveFile());
        panel.findViewById(R.id.script_clear).setOnClickListener(v -> clearOutput());
    }

    // ---------------------------------------------------------------- opening

    public boolean isVisible() {
        return panel.getVisibility() == View.VISIBLE;
    }

    public void open() {
        activity.hideHomeForScript();
        if (code.getText().length() == 0) {
            code.setText(defaultScript());
        }
        panel.setVisibility(View.VISIBLE);
        panel.requestFocus();
    }

    public void close() {
        if (running) {
            toast(activity.getString(R.string.script_stop_first));
            return;
        }
        hideKeyboard();
        saveCurrent();
        panel.setVisibility(View.GONE);
    }

    private String defaultScript() {
        String saved = loadCurrent();
        if (saved != null) return saved;
        return asset("overview");
    }

    private String asset(String name) {
        try (InputStream input = activity.getAssets().open("scripts/" + name + ".py")) {
            String text = read(input);
            return text == null ? "" : text;
        } catch (IOException ignored) {
            return "";
        }
    }

    private String loadCurrent() {
        File file = new File(activity.getFilesDir(), "scripts/current.py");
        if (!file.isFile()) return null;
        try (InputStream input = new FileInputStream(file)) {
            return read(input);
        } catch (IOException ignored) {
            return null;
        }
    }

    private void saveCurrent() {
        File file = new File(activity.getFilesDir(), "scripts/current.py");
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(code.getText().toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // The editor keeps working even when the scratch copy cannot be saved.
        }
    }

    // ------------------------------------------------------------------ running

    private void runOrStop() {
        if (running) {
            stop();
        } else {
            start();
        }
    }

    private void start() {
        hideKeyboard();
        saveCurrent();
        clearOutput();
        running = true;
        ((TextView) panel.findViewById(R.id.script_run))
                .setText(R.string.script_stop);
        setState(activity.getString(R.string.script_running));

        String source = code.getText().toString();
        host = new ScriptHost(activity.scriptLibraryName(), activity.scriptLibrary(), this);
        final ScriptHost current = host;
        final long started = System.currentTimeMillis();
        thread = new Thread(null, () -> {
            String result;
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(activity.getApplicationContext()));
                }
                result = Python.getInstance().getModule("asmrun")
                        .callAttr("run", current, source).toString();
            } catch (Throwable error) {
                print(String.valueOf(error.getMessage()) + "\n", true);
                result = "error";
            }
            final String status = result;
            final double seconds = (System.currentTimeMillis() - started) / 1000.0;
            activity.runOnUiThread(() -> finishRun(current, status, seconds));
        }, "script", 8 * 1024 * 1024L);
        thread.start();
    }

    private void finishRun(ScriptHost finished, String status, double seconds) {
        running = false;
        host = null;
        thread = null;
        flush();
        ((TextView) panel.findViewById(R.id.script_run)).setText(R.string.script_run);
        String time = String.format(Locale.ROOT, "%.1f", seconds);
        int label = "ok".equals(status) ? R.string.script_done
                : "stopped".equals(status) ? R.string.script_stopped
                : R.string.script_failed;
        setState(activity.getString(label, time));
        if (finished.changed()) activity.onScriptChanged();
    }

    private void stop() {
        if (host != null) host.cancel();
        setState(activity.getString(R.string.script_stopping));
        if (Python.isStarted()) {
            new Thread(() -> {
                try {
                    Python.getInstance().getModule("asmrun").callAttr("stop");
                } catch (Throwable ignored) {
                    // A script that already finished needs no stop.
                }
            }, "script-stop").start();
        }
    }

    // ------------------------------------------------------------- file access

    private void openFile() {
        if (running) {
            toast(activity.getString(R.string.script_stop_first));
            return;
        }
        openScript.launch(new String[]{"text/x-python", "text/plain",
                "application/octet-stream"});
    }

    private void onScriptPicked(Uri uri) {
        if (uri == null) return;
        try (InputStream input = activity.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException(activity.getString(R.string.cannot_open));
            String text = read(input);
            if (text == null) {
                toast(activity.getString(R.string.script_too_big));
                return;
            }
            new AlertDialog.Builder(activity)
                    .setMessage(R.string.script_warning)
                    .setPositiveButton(R.string.script_open, (dialog, which) -> {
                        code.setText(text);
                        code.setSelection(0);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        } catch (IOException | SecurityException error) {
            toast(String.valueOf(error.getMessage()));
        }
    }

    private void saveFile() {
        if (running) {
            toast(activity.getString(R.string.script_stop_first));
            return;
        }
        saveScript.launch("droiddisasm_script.py");
    }

    private void onSaveTarget(Uri uri) {
        if (uri == null) return;
        try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException(activity.getString(R.string.cannot_write));
            out.write(code.getText().toString().getBytes(StandardCharsets.UTF_8));
            toast(activity.getString(R.string.saved, "script.py"));
        } catch (IOException | SecurityException error) {
            toast(String.valueOf(error.getMessage()));
        }
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = input.read(chunk)) > 0) {
            data.write(chunk, 0, count);
            if (data.size() > MAX_SCRIPT) return null;
        }
        return new String(data.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- examples

    private void showExamples() {
        if (running) {
            toast(activity.getString(R.string.script_stop_first));
            return;
        }
        String[] labels = new String[EXAMPLE_LABELS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = activity.getString(EXAMPLE_LABELS[i]);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.script_examples)
                .setItems(labels, (dialog, which) -> {
                    code.setText(asset(EXAMPLES[which]));
                    code.setSelection(0);
                })
                .show();
    }

    // ------------------------------------------------------------------ output

    private void clearOutput() {
        buffer.clear();
        errorSpans.clear();
        output.setText("");
        setState("");
    }

    private void setState(String text) {
        state.setText(activity.getString(R.string.script_output) + "  \u00b7  " + text);
    }

    @Override
    public void print(String text, boolean error) {
        if (text == null) return;
        synchronized (buffer) {
            int start = buffer.length();
            buffer.append(text);
            if (error) errorSpans.add(new int[]{start, buffer.length()});
            if (buffer.length() > MAX_OUTPUT) {
                int trim = buffer.length() - MAX_OUTPUT;
                buffer.delete(0, trim);
                java.util.Iterator<int[]> iterator = errorSpans.iterator();
                while (iterator.hasNext()) {
                    int[] span = iterator.next();
                    span[0] -= trim;
                    span[1] = Math.min(span[1] - trim, buffer.length());
                    if (span[1] <= 0) iterator.remove();
                    else if (span[0] < 0) span[0] = 0;
                }
            }
            if (flushPosted) return;
            flushPosted = true;
        }
        activity.runOnUiThread(() -> activity.getWindow().getDecorView()
                .postDelayed(this::flush, 100L));
    }

    private void flush() {
        SpannableStringBuilder chunk = new SpannableStringBuilder();
        synchronized (buffer) {
            flushPosted = false;
            if (buffer.length() == 0) return;
            chunk.append(buffer);
            for (int[] span : errorSpans) {
                if (span[1] > span[0]) {
                    chunk.setSpan(new ForegroundColorSpan(
                                    activity.getColor(R.color.ab_edge_not_taken)),
                            span[0], span[1], SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            buffer.clear();
            errorSpans.clear();
        }
        SpannableStringBuilder merged = new SpannableStringBuilder(output.getText());
        merged.append(chunk);
        if (merged.length() > MAX_OUTPUT) {
            merged.delete(0, merged.length() - MAX_OUTPUT);
        }
        output.setText(merged);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    // --------------------------------------------------------------- callbacks

    @Override
    public boolean isBookmarked(long address) {
        return activity.scriptBookmarked(address);
    }

    @Override
    public void setBookmarked(long address, boolean on) {
        activity.scriptSetBookmarked(address, on);
    }

    @Override
    public void changed() {
        activity.runOnUiThread(activity::onScriptChanged);
    }

    // ----------------------------------------------------------------- helpers

    private void hideKeyboard() {
        InputMethodManager manager = activity.getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(code.getWindowToken(), 0);
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}
