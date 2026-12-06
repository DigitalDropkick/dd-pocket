package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;

import java.util.*;

/** Two-column logical graph; geometry encodes the roles of heard origin and local receiver. */
final class MeshLinks extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<String> edges = Collections.emptyList();

    MeshLinks(Context c) {
        super(c);
    }

    void show(MeshHistory data) {
        edges = new ArrayList<>(data.links.keySet());
        setContentDescription(
                "Apparently direct logical links, origin to receiver. "
                        + String.join("; ", edges.subList(0, Math.min(8, edges.size()))));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, h = getHeight(), w = getWidth();
        p.setColor(0xff9db3c8);
        p.setTextSize(12 * d);
        c.drawText("Reported origin", 4 * d, 16 * d, p);
        c.drawText("Receiving radio", w * .62f, 16 * d, p);
        Set<String> left = new LinkedHashSet<>(), right = new LinkedHashSet<>();
        List<String[]> visible = new ArrayList<>();
        for (String e : edges.subList(0, Math.min(8, edges.size()))) {
            String[] pair = e.split(" → ", 2);
            if (pair.length == 2) {
                left.add(pair[0]);
                right.add(pair[1]);
                visible.add(pair);
            }
        }
        Map<String, Float> ly = positions(left, h, d), ry = positions(right, h, d);
        for (String[] link : visible) {
            float y = ly.get(link[0]), z = ry.get(link[1]);
            p.setColor(0xff4ec89f);
            p.setStrokeWidth(1.4f * d);
            c.drawLine(w * .31f, y, w * .62f, z, p);
        }
        p.setTextSize(11 * d);
        for (Map.Entry<String, Float> n : ly.entrySet()) {
            p.setColor(0xff9bebd1);
            c.drawCircle(w * .31f, n.getValue(), 3 * d, p);
            c.drawText(n.getKey(), 3 * d, n.getValue() + 3 * d, p);
        }
        for (Map.Entry<String, Float> n : ry.entrySet()) {
            p.setColor(0xff77d7ef);
            c.drawCircle(w * .62f, n.getValue(), 3 * d, p);
            c.drawText(n.getKey(), w * .64f, n.getValue() + 3 * d, p);
        }
        if (edges.isEmpty()) {
            p.setColor(0xff97a6b5);
            c.drawText("Awaiting qualified receiving-link evidence", 5 * d, h * .6f, p);
        }
    }

    private static Map<String, Float> positions(Set<String> nodes, float h, float d) {
        Map<String, Float> out = new LinkedHashMap<>();
        int n = 0;
        for (String node : nodes) out.put(node, 24 * d + (++n) * (h - 27 * d) / (nodes.size() + 1));
        return out;
    }
}
