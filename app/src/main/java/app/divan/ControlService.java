package app.divan;

import android.accessibilityservice.*;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import org.json.*;

/** Выполняет касания друга. Зовёт его только ShareService и только пока управление выдано. */
public class ControlService extends AccessibilityService {
    static ControlService now;
    @Override protected void onServiceConnected() { now = this; ShareService.onChange.run(); }
    @Override public boolean onUnbind(android.content.Intent i) { now = null; ShareService.onChange.run(); return false; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    void play(JSONObject m) throws JSONException {
        switch (m.optString("k")) {
            case "back": performGlobalAction(GLOBAL_ACTION_BACK); return;
            case "home": performGlobalAction(GLOBAL_ACTION_HOME); return;
            case "apps": performGlobalAction(GLOBAL_ACTION_RECENTS); return;
        }
        JSONArray g = m.getJSONArray("g"); if (g.length() < 2 || g.length() > 800) return;
        DisplayMetrics d = new DisplayMetrics(); ((android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(d);
        Path p = new Path(); p.moveTo(at(g, 0, d.widthPixels), at(g, 1, d.heightPixels));
        for (int i = 2; i + 1 < g.length(); i += 2) p.lineTo(at(g, i, d.widthPixels), at(g, i + 1, d.heightPixels));
        long ms = Math.max(40, Math.min(5000, m.optLong("ms", 60)));
        dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }
    private static float at(JSONArray g, int i, int size) throws JSONException { return (float) Math.max(0, Math.min(size - 1, g.getDouble(i) * size)); }
}
