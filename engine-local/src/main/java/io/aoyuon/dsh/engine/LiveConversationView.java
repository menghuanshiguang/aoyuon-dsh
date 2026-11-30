package io.aoyuon.dsh.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.util.Log;
import android.widget.TextView;
import io.aoyuon.dsh.domain.ContentDigest;
import io.aoyuon.dsh.domain.DisplayEntry;
import io.aoyuon.dsh.domain.DisplayReplay;
import io.aoyuon.dsh.domain.LiveTextDelta;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Draws the display rows from :domain. Replay clears the preview first, so no snapshot text is
 * ever counted as a live increment; DRAW evidence comes only from post-replay live deltas.
 */
final class LiveConversationView extends TextView {
    static final String TAG = "AoyuonLive";
    private final Map<String, DisplayEntry> entries = new LinkedHashMap<>();
    private LiveTextDelta latest;
    private long generation;
    private long appliedAtNanos;
    private int liveDeltas;
    private int drawn;

    LiveConversationView(Context context) {
        super(context);
        setTextSize(18);
        setPadding(24, 16, 24, 16);
    }

    /** hello: clear the old preview, then rebuild from the replayed rows. */
    void applyReplay(DisplayReplay replay) {
        entries.clear();
        for (DisplayEntry entry : replay.getEntries()) entries.put(entry.getId(), entry);
        latest = null;
        liveDeltas = 0;
        drawn = 0;
        generation = replay.getGeneration();
        render();
        // Sampled after the rebuilt rows are set, so it is the real apply time of this generation.
        appliedAtNanos = System.nanoTime();
        Log.i(TAG, "REPLAY generation=" + generation + " rows=" + replay.getEntries().size()
                + " completed=" + replay.getCompleted());
    }

    void upsert(DisplayEntry entry) {
        entries.put(entry.getId(), entry);
        render();
    }

    void appendDelta(LiveTextDelta delta) {
        latest = delta;
        liveDeltas++;
    }

    private void render() {
        StringBuilder text = new StringBuilder();
        for (DisplayEntry entry : entries.values()) {
            if (text.length() > 0) text.append('\n');
            text.append(row(entry));
        }
        setText(text.toString());
    }

    /** Every assistant row currently rendered, concatenated in entries order with no separator. */
    private String drawnText() {
        StringBuilder text = new StringBuilder();
        for (DisplayEntry entry : entries.values()) {
            if (entry instanceof DisplayEntry.AssistantText) {
                text.append(((DisplayEntry.AssistantText) entry).getText());
            }
        }
        return text.toString();
    }

    /** Assistant prose only: tool rows growing must never count as streaming progress. */
    private int assistantCharacters() {
        int total = 0;
        for (DisplayEntry entry : entries.values()) {
            if (entry instanceof DisplayEntry.AssistantText) {
                total += ((DisplayEntry.AssistantText) entry).getText().length();
            }
        }
        return total;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (latest == null || drawn == liveDeltas || liveDeltas == 0 || appliedAtNanos == 0L) return;
        if (!isShown() || getWindowVisibility() != VISIBLE) return;
        drawn = liveDeltas;
        try {
            JSONObject event = new JSONObject()
                    .put("sessionId", latest.getSessionId())
                    .put("assistantTextSha256", ContentDigest.sha256Hex(drawnText()))
                    .put("turn", latest.getTurn())
                    .put("attemptId", latest.getAttemptId())
                    .put("index", latest.getIndex())
                    .put("liveDeltas", liveDeltas)
                    .put("assistantCharacters", assistantCharacters())
                    .put("characters", getText().length())
                    .put("generation", generation)
                    .put("appliedAtNanos", appliedAtNanos)
                    .put("atNanos", System.nanoTime());
            Log.i(TAG, "DRAW " + event.toString());
        } catch (JSONException error) {
            Log.e(TAG, "Could not encode draw evidence");
        }
    }

    private static String row(DisplayEntry entry) {
        if (entry instanceof DisplayEntry.Tool) {
            DisplayEntry.Tool tool = (DisplayEntry.Tool) entry;
            String state = tool.getFailed() ? "failed" : tool.getDone() ? "done" : "running";
            return "[" + tool.getName() + " " + state + "] " + (tool.getDetail() == null ? "" : tool.getDetail());
        }
        if (entry instanceof DisplayEntry.AssistantText) return ((DisplayEntry.AssistantText) entry).getText();
        if (entry instanceof DisplayEntry.User) return ((DisplayEntry.User) entry).getText();
        return ((DisplayEntry.Status) entry).getText();
    }
}
