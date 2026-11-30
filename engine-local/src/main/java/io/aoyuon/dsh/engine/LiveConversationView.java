package io.aoyuon.dsh.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.util.Log;
import android.widget.TextView;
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
    private final Map<String, String> rows = new LinkedHashMap<>();
    private LiveTextDelta latest;
    private long replayedAtNanos;
    private int liveDeltas;
    private int appended;
    private int drawn;

    LiveConversationView(Context context) {
        super(context);
        setTextSize(18);
        setPadding(24, 16, 24, 16);
    }

    /** hello: clear the old preview, then rebuild from the replayed rows. */
    void applyReplay(DisplayReplay replay) {
        rows.clear();
        for (DisplayEntry entry : replay.getEntries()) rows.put(entry.getId(), render(entry));
        latest = null;
        liveDeltas = 0;
        appended = 0;
        drawn = 0;
        replayedAtNanos = System.nanoTime();
        render();
        Log.i(TAG, "REPLAY rows=" + replay.getEntries().size() + " completed=" + replay.getCompleted());
    }

    void upsert(DisplayEntry entry) {
        rows.put(entry.getId(), render(entry));
        render();
    }

    void appendDelta(LiveTextDelta delta) {
        latest = delta;
        liveDeltas++;
        appended++;
    }

    private void render() {
        StringBuilder text = new StringBuilder();
        for (String row : rows.values()) {
            if (text.length() > 0) text.append('\n');
            text.append(row);
        }
        setText(text.toString());
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (latest == null || drawn == liveDeltas || liveDeltas == 0 || replayedAtNanos == 0L) return;
        if (!isShown() || getWindowVisibility() != VISIBLE) return;
        drawn = liveDeltas;
        try {
            JSONObject event = new JSONObject()
                    .put("sessionId", latest.getSessionId())
                    .put("turn", latest.getTurn())
                    .put("attemptId", latest.getAttemptId())
                    .put("index", latest.getIndex())
                    .put("liveDeltas", liveDeltas)
                    .put("characters", getText().length())
                    .put("replayedAtNanos", replayedAtNanos)
                    .put("atNanos", System.nanoTime());
            Log.i(TAG, "DRAW " + event.toString());
        } catch (JSONException error) {
            Log.e(TAG, "Could not encode draw evidence");
        }
    }

    private static String render(DisplayEntry entry) {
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
