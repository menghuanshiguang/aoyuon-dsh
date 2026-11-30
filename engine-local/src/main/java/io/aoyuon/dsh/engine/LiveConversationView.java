package io.aoyuon.dsh.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.util.Log;
import android.widget.TextView;
import io.aoyuon.dsh.domain.LiveTextDelta;
import org.json.JSONException;
import org.json.JSONObject;

/** Draws the actual model deltas; evidence is recorded after TextView draws them. */
final class LiveConversationView extends TextView {
    static final String TAG = "AoyuonLive";
    private final StringBuilder transcript = new StringBuilder();
    private LiveTextDelta latest;
    private int appended;
    private int drawn;

    LiveConversationView(Context context) {
        super(context);
        setTextSize(18);
        setPadding(24, 16, 24, 16);
    }

    void appendDelta(LiveTextDelta delta) {
        if (latest != null && !latest.getAttemptId().equals(delta.getAttemptId())) transcript.append("\n\n");
        transcript.append(delta.getText());
        latest = delta;
        appended++;
        setText(transcript.toString());
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (latest == null || drawn == appended || !isShown() || getWindowVisibility() != VISIBLE) return;
        drawn = appended;
        try {
            JSONObject event = new JSONObject()
                    .put("sessionId", latest.getSessionId())
                    .put("turn", latest.getTurn())
                    .put("attemptId", latest.getAttemptId())
                    .put("index", latest.getIndex())
                    .put("receivedDeltas", drawn)
                    .put("characters", transcript.length())
                    .put("atNanos", System.nanoTime());
            Log.i(TAG, "DRAW " + event.toString());
        } catch (JSONException error) {
            Log.e(TAG, "Could not encode draw evidence");
        }
    }
}
