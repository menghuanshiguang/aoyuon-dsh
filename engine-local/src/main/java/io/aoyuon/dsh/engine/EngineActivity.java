package io.aoyuon.dsh.engine;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class EngineActivity extends Activity {
    private static final String TAG = "AoyuonEngine";
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private TextView status;

    private static native int startNode(String entry, String state, String nativeDir);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setText(STARTED.get() ? "Node 启动已触发" : "等待启动 DSH");
        Button start = new Button(this);
        start.setText("启动 DSH");
        start.setOnClickListener(view -> launch(false));
        content.addView(status);
        content.addView(start);
        setContentView(content);
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("smoke", false)) launch(true);
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("dsh", false)) launch(false);
    }

    private void launch(boolean nodeOnly) {
        if (!STARTED.compareAndSet(false, true)) return;
        updateStatus("正在启动引擎");
        new Thread(() -> {
            try {
                File state = new File(getFilesDir(), "engine-state");
                ensureDirectory(new File(state, "tmp"));
                File runtime = getDir("engine-runtime", MODE_PRIVATE);
                if (!nodeOnly) extractRuntime(runtime);
                String entryName = nodeOnly ? "node-smoke.cjs" : "dsh-engine.mjs";
                File entry = copyAsset(runtime, entryName);
                if (!nodeOnly) copyAsset(runtime, "android.patch.yml");
                System.loadLibrary("aoyuon_engine");
                int code = startNode(entry.getAbsolutePath(), state.getAbsolutePath(), getApplicationInfo().nativeLibraryDir);
                Log.i(TAG, "node exit=" + code);
                updateStatus("Node 退出码 " + code);
            } catch (Exception | LinkageError error) {
                Log.e(TAG, "Node startup failed", error);
                updateStatus("Node 启动失败，详见 logcat");
            }
        }, "aoyuon-node").start();
    }

    private File copyAsset(File runtime, String name) throws IOException {
        File file = new File(runtime, name);
        try (InputStream input = getAssets().open(name); OutputStream output = new FileOutputStream(file)) {
            copy(input, output);
        }
        return file;
    }

    private void extractRuntime(File directory) throws IOException {
        String prefix = directory.getCanonicalPath() + File.separator;
        try (ZipInputStream input = new ZipInputStream(getAssets().open("dsh-runtime.zip"))) {
            for (ZipEntry entry; (entry = input.getNextEntry()) != null;) {
                File file = new File(directory, entry.getName());
                if (!file.getCanonicalPath().startsWith(prefix)) throw new IOException("Invalid engine archive path");
                if (entry.isDirectory()) {
                    ensureDirectory(file);
                } else {
                    ensureDirectory(file.getParentFile());
                    try (OutputStream output = new FileOutputStream(file)) {
                        copy(input, output);
                    }
                }
                input.closeEntry();
            }
        }
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot prepare engine directory");
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[32768];
        for (int read; (read = input.read(buffer)) != -1;) output.write(buffer, 0, read);
    }

    private void updateStatus(String message) {
        runOnUiThread(() -> status.setText(message));
    }
}
