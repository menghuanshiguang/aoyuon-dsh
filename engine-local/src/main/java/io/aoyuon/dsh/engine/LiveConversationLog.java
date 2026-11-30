package io.aoyuon.dsh.engine;

import android.util.Log;
import io.aoyuon.dsh.domain.DisplayEntry;
import io.aoyuon.dsh.domain.DisplayReplay;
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

/** Saves exact received frame text (not a replay) in the private cache and forwards rows to the UI. */
final class LiveConversationLog implements LiveConversationObserver, Closeable {
    private final Consumer<DisplayReplay> replay;
    private final Consumer<DisplayEntry> entry;
    private final Consumer<LiveTextDelta> text;
    private final BufferedWriter output;
    private String session = "";

    LiveConversationLog(File file, Consumer<DisplayReplay> replay, Consumer<DisplayEntry> entry,
                        Consumer<LiveTextDelta> text) throws IOException {
        this.replay = replay;
        this.entry = entry;
        this.text = text;
        output = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
    }

    @Override public void onStage(String sessionId, String operation) {
        session = sessionId;
        append("stage", sessionId, System.nanoTime(), "operation", operation);
        Log.i(LiveConversationView.TAG, operation);
    }

    @Override public void onFrame(String sessionId, long receivedNanos, String wire) {
        append("wire", sessionId, receivedNanos, "wire", wire);
    }

    @Override public void onReplay(DisplayReplay value) {
        try {
            JSONObject row = new JSONObject()
                    .put("kind", "replay")
                    .put("generation", value.getGeneration())
                    .put("requestedAtNanos", System.nanoTime())
                    .put("rows", value.getEntries().size());
            output.write(row.toString());
            output.newLine();
            output.flush();
        } catch (IOException | JSONException failure) {
            throw new IllegalStateException("Could not record replay", failure);
        }
        replay.accept(value);
    }

    @Override public void onEntry(DisplayEntry value) {
        append("entry", session, System.nanoTime(), "id", value.getId());
        entry.accept(value);
    }

    @Override public void onText(LiveTextDelta delta) {
        text.accept(delta);
    }

    private void append(String kind, String sessionId, long atNanos, String key, String value) {
        try {
            JSONObject row = new JSONObject().put("kind", kind).put("atNanos", atNanos).put(key, value);
            // Every sessionId that is written must match the trace: an empty one would not.
            if (!sessionId.isEmpty()) row.put("sessionId", sessionId);
            output.write(row.toString());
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
