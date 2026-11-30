package io.aoyuon.dsh.engine;

import android.app.Activity;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.aoyuon.dsh.domain.LocalContractMismatch;
import io.aoyuon.dsh.domain.LocalEngineClient;
import io.aoyuon.dsh.domain.LocalEngineConnection;
import io.aoyuon.dsh.domain.LocalEngineEndpoint;
import io.aoyuon.dsh.domain.LocalEngineHealth;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class EngineActivity extends Activity {
    private static final String TAG = "AoyuonEngine";
    private static final String CLIENT_TAG = "AoyuonClient";
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static volatile LocalEngineConnection connection;
    private TextView status;

    private static native int startNode(String entry, String state, String nativeDir, int readyFd);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setText(connection != null ? "DSH 已连接" : STARTED.get() ? "Node 启动已触发" : "等待启动 DSH");
        Button start = new Button(this);
        start.setText("启动 DSH");
        start.setOnClickListener(view -> launch(false, false));
        content.addView(status);
        content.addView(start);
        setContentView(content);
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("smoke", false)) launch(true, false);
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("dsh", false)) {
            launch(false, getIntent().getBooleanExtra("verifyMismatch", false));
        }
    }

    private void launch(boolean nodeOnly, boolean verifyMismatch) {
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
                String libraries = getApplicationInfo().nativeLibraryDir;
                int code;
                if (nodeOnly) {
                    code = startNode(entry.getAbsolutePath(), state.getAbsolutePath(), libraries, -1);
                } else {
                    ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                    try (ParcelFileDescriptor writer = pipe[1]) {
                        new Thread(() -> connectClient(pipe[0], verifyMismatch), "aoyuon-client").start();
                        code = startNode(entry.getAbsolutePath(), state.getAbsolutePath(), libraries, writer.getFd());
                    }
                }
                Log.i(TAG, "node exit=" + code);
                updateStatus("Node 退出码 " + code);
            } catch (Exception | LinkageError error) {
                Log.e(TAG, "Node startup failed", error);
                updateStatus("Node 启动失败，详见 logcat");
            }
        }, "aoyuon-node").start();
    }

    private void connectClient(ParcelFileDescriptor reader, boolean verifyMismatch) {
        try {
            LocalEngineEndpoint endpoint;
            try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(reader)) {
                int port = Integer.parseInt(readEndpointField(input, 5));
                endpoint = LocalEngineEndpoint.fromHost(port, readEndpointField(input, 2048));
            }
            LocalEngineClient client = new LocalEngineClient();
            if (verifyMismatch) {
                LocalEngineHealth rejected = client.verifyMismatchRejection(endpoint);
                Log.i(CLIENT_TAG, "Rejected stale contract: " + healthEvidence(rejected));
            }
            LocalEngineConnection opened = client.connect(endpoint);
            connection = opened;
            Log.i(CLIENT_TAG, "Matching contract: " + healthEvidence(opened.getHealth()));
            Log.i(CLIENT_TAG, "WebSocket upgrade HTTP " + opened.getWebSocketStatus() + " /api/remote.mux");
            updateStatus("DSH 已连接");
        } catch (LocalContractMismatch error) {
            Log.e(CLIENT_TAG, "Local handshake failed: contract mismatch " + healthEvidence(error.getHealth()));
            updateStatus("DSH 契约不匹配，已拒绝连接");
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            Log.e(CLIENT_TAG, "Local handshake failed: " + error.getClass().getSimpleName());
            updateStatus("DSH 握手失败，详见 logcat");
        }
    }

    private static String healthEvidence(LocalEngineHealth health) {
        return "health HTTP " + health.getStatus() + " clientHash=" + health.getClientHash()
                + " engineHash=" + health.getEngineHash();
    }

    private static String readEndpointField(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream field = new ByteArrayOutputStream();
        for (int value; (value = input.read()) >= 0;) {
            if (value == '\n') return new String(field.toByteArray(), StandardCharsets.US_ASCII);
            if (value < 0x21 || value > 0x7e || field.size() >= maxBytes) break;
            field.write(value);
        }
        throw new IOException("Invalid local endpoint frame");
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
