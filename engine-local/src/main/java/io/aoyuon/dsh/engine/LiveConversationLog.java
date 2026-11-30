package io.aoyuon.dsh.engine;

import android.util.Log;
import io.aoyuon.dsh.domain.LiveConversationObserver;
import io.aoyuon.dsh.domain.LiveTextDelta;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

/** Saves exact received frame text (not an artificial replay) in the private cache. */
final class LiveConversationLog implements LiveConversationObserver, Closeable {
    private final Consumer<LiveTextDelta> text;
    private final BufferedWriter output;

    LiveConversationLog(File file, Consumer<LiveTextDelta> text) throws IOException {
        this.text = text;
        output = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
    }

    @Override public void onStage(String sessionId, String operation) {
        append("stage", sessionId, System.nanoTime(), "operation", operation);
        Log.i(LiveConversationView.TAG, operation);
    }

    @Override public void onFrame(String sessionId, long receivedNanos, String wire) {
        append("wire", sessionId, receivedNanos, "wire", wire);
    }

    @Override public void onText(LiveTextDelta delta) {
        text.accept(delta);
    }

    private void append(String kind, String sessionId, long atNanos, String key, String value) {
        try {
            JSONObject entry = new JSONObject().put("kind", kind).put("sessionId", sessionId)
                    .put("atNanos", atNanos).put(key, value);
            output.write(entry.toString());
            output.newLine();
            output.flush();
        } catch (IOException | JSONException failure) {
            throw new IllegalStateException("Could not record live event", failure);
        }
    }

    @Override public void close() throws IOException {
        output.close();
    }
}
