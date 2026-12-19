package com.digitaldropkick.pocket;

import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.accessibility.*;

import org.json.JSONObject;

import java.util.*;

/**
 * Virtual buttons expose the exact Canvas points to TalkBack, keyboard tools and large-text users.
 */
final class RadarAccessibility extends AccessibilityNodeProvider {
    private final RfPlot plot;
    private final Map<String, Integer> ids = new HashMap<>();
    private final Map<Integer, Integer> positions = new LinkedHashMap<>();
    private int next = 1, focus = -1, hover = -1;

    RadarAccessibility(RfPlot plot) {
        this.plot = plot;
    }

    void layout() {
        positions.clear();
        for (int i = 0; i < plot.hits.size(); i++) {
            String key = RfEvidence.addressKey(plot.hits.get(i));
            Integer id = ids.get(key);
            if (id == null) {
                id = next++;
                ids.put(key, id);
            }
            positions.put(id, i);
        }
        ids.values().retainAll(positions.keySet());
        if (!positions.containsKey(focus)) focus = -1;
        if (!positions.containsKey(hover)) hover = -1;
    }

    @Override
    public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
        if (id == View.NO_ID) {
            AccessibilityNodeInfo root = AccessibilityNodeInfo.obtain(plot);
            plot.onInitializeAccessibilityNodeInfo(root);
            for (int child : positions.keySet()) root.addChild(plot, child);
            return root;
        }
        Integer i = positions.get(id);
        if (i == null || i >= plot.hits.size()) return null;
        JSONObject row = plot.hits.get(i);
        PointF point = plot.points.get(i);
        int radius = Math.round(12 * plot.getResources().getDisplayMetrics().density);
        Rect bounds =
                new Rect(
                        (int) point.x - radius,
                        (int) point.y - radius,
                        (int) point.x + radius,
                        (int) point.y + radius);
        if (!bounds.intersect(0, 0, plot.getWidth(), plot.getHeight())) return null;
        AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain();
        node.setSource(plot, id);
        node.setParent(plot);
        node.setPackageName(plot.getContext().getPackageName());
        node.setClassName("android.widget.Button");
        String label = DeviceRecognition.assetLabel(row);
        if (label.isEmpty()) label = row.optString("label");
        if (label.isEmpty())
            label =
                    RfEvidence.WIFI.equals(row.optString("src")) && row.has("ssid_state")
                            ? WifiFamily.ssid(row)
                            : RadioLabel.title(row);
        node.setContentDescription(
                "Radar point · "
                        + row.optString("src")
                        + " · "
                        + row.optString("addr")
                        + " · "
                        + label
                        + " · "
                        + row.optInt("rssi")
                        + " dBm · "
                        + SignalReading.evidence(row)
                        + (row.has("signal_group")?" · "+row.optString("signal_group")+" · "+row.optString("signal_pattern"):"")
                        + (row.optBoolean("signal_highlight")?" · Highlighted":"")
                        + (row.has("review_status") ? " · " + row.optString("review_status") : "")
                        + (row.optString("relationship").isEmpty()
                                        || "Familiar".equals(row.optString("relationship"))
                                ? ""
                                : " · " + row.optString("relationship"))
                        + (row.optBoolean("site_expected") ? " · expected here" : ""));
        node.setBoundsInParent(bounds);
        int[] xy = new int[2];
        plot.getLocationOnScreen(xy);
        bounds.offset(xy[0], xy[1]);
        node.setBoundsInScreen(bounds);
        Rect visible = new Rect();
        boolean shown = plot.getGlobalVisibleRect(visible);
        // Global visible rect uses root-view coordinates; screen offset includes the window origin.
        int[] origin = new int[2];
        plot.getRootView().getLocationOnScreen(origin);
        visible.offset(origin[0], origin[1]);
        node.setVisibleToUser(shown && Rect.intersects(visible, bounds));
        node.setEnabled(true);
        node.setFocusable(true);
        node.setClickable(true);
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
        node.setAccessibilityFocused(id == focus);
        node.addAction(
                id == focus
                        ? AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                        : AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS);
        return node;
    }

    @Override
    public boolean performAction(int id, int action, Bundle args) {
        if (id == View.NO_ID) return plot.performAccessibilityAction(action, args);
        Integer index = positions.get(id);
        if (index == null || index >= plot.hits.size()) return false;
        if (action == AccessibilityNodeInfo.ACTION_CLICK) {
            plot.pick.show(plot.hits.get(index));
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS && focus != id) {
            if (focus != -1) event(focus, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
            focus = id;
            event(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS && focus == id) {
            focus = -1;
            event(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
            return true;
        }
        return false;
    }

    boolean hover(float x, float y, boolean exit) {
        AccessibilityManager m = plot.getContext().getSystemService(AccessibilityManager.class);
        if (m == null || !m.isTouchExplorationEnabled()) return false;
        double nearest = 24 * plot.getResources().getDisplayMetrics().density;
        int target = -1;
        if (!exit)
            for (Map.Entry<Integer, Integer> entry : positions.entrySet()) {
                PointF p = plot.points.get(entry.getValue());
                double delta = Math.hypot(p.x - x, p.y - y);
                if (delta <= nearest) {
                    nearest = delta;
                    target = entry.getKey();
                }
            }
        if (hover != target) {
            if (target != -1) event(target, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER);
            if (hover != -1) event(hover, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT);
            hover = target;
        }
        return target != -1 || exit;
    }

    private void event(int id, int kind) {
        if (plot.getParent() == null) return;
        AccessibilityEvent e = AccessibilityEvent.obtain(kind);
        e.setSource(plot, id);
        e.setPackageName(plot.getContext().getPackageName());
        e.setClassName("android.widget.Button");
        plot.getParent().requestSendAccessibilityEvent(plot, e);
    }
}
