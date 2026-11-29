package io.aoyuon.dsh.engine;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

public final class EngineActivity extends Activity {
    private static final String TAG = "AoyuonEngine";
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private TextView status;

    private static native int startNode(String entry);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setText(STARTED.get() ? "Node 启动已触发" : "等待启动 Node");
        Button start = new Button(this);
        start.setText("启动 Node");
        start.setOnClickListener(view -> launch());
        content.addView(status);
        content.addView(start);
        setContentView(content);
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("smoke", false)) launch();
    }

    private void launch() {
        if (!STARTED.compareAndSet(false, true)) return;
        updateStatus("正在启动 Node");
        new Thread(() -> {
            try {
                File entry = new File(getFilesDir(), "node-smoke.cjs");
                try (InputStream input = getAssets().open("node-smoke.cjs");
                     FileOutputStream output = new FileOutputStream(entry)) {
                    byte[] buffer = new byte[8192];
                    for (int read; (read = input.read(buffer)) != -1;) output.write(buffer, 0, read);
                }
                System.loadLibrary("aoyuon_engine");
                int code = startNode(entry.getAbsolutePath());
                Log.i(TAG, "node exit=" + code);
                updateStatus("Node 退出码 " + code);
            } catch (Exception | LinkageError error) {
                Log.e(TAG, "Node startup failed", error);
                updateStatus("Node 启动失败，详见 logcat");
            }
        }, "aoyuon-node").start();
    }

    private void updateStatus(String message) {
        runOnUiThread(() -> status.setText(message));
    }
}
