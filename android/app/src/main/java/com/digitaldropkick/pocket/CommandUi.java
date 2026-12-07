package com.digitaldropkick.pocket;

import static com.digitaldropkick.pocket.RfPlot.*;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

final class CommandUi {
    final android.app.Activity a;
    final LinearLayout root, body, nav;
    final ScrollView scroll;
    final TextView subtitleView;
    private static final String[] TABS = {
        "Home", "Live", "Device ID", "Inventory", "Surveys", "Evidence"
    };

    int dp(float x) {
        return Math.round(x * a.getResources().getDisplayMetrics().density);
    }

    void pad(View v, int l, int t, int r, int b) {
        v.setPadding(dp(l), dp(t), dp(r), dp(b));
    }

    GradientDrawable bg(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row(LinearLayout parent) {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(l);
        return l;
    }

    TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    TextView label(LinearLayout parent, String s, float size, int color) {
        TextView t = text(s, size, color, false);
        pad(t, 0, 3, 0, 3);
        parent.addView(t);
        return t;
    }

    TextView mono(LinearLayout parent, String s, int size, int color) {
        TextView t = label(parent, s, size, color);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    void margin(View v, int top) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
        p.topMargin = dp(top);
        v.setLayoutParams(p);
    }

    void weighted(LinearLayout r, View v) {
        r.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
    }

    void section(String s) {
        section(body, s);
    }

    void section(LinearLayout parent, String s) {
        TextView h = text(s, 19, TEXT, true);
        h.setAccessibilityHeading(true);
        pad(h, 0, 17, 0, 8);
        parent.addView(h);
    }

    LinearLayout card() {
        return card(body);
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout l = col();
        l.setBackground(bg(PANEL, GRID, 14));
        pad(l, 13, 10, 13, 10);
        parent.addView(l);
        margin(l, 5);
        return l;
    }

    void clickable(View v, Runnable action) {
        v.setFocusable(true);
        v.setOnClickListener(x -> action.run());
    }

    TextView button(LinearLayout r, String title, int color, Runnable action) {
        TextView b = text(title, 14, color, true);
        b.setGravity(Gravity.CENTER);
        pad(b, 6, 8, 6, 8);
        b.setMinHeight(dp(47));
        b.setBackground(bg(0xff172735, GRID, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (r.getChildCount() > 0) lp.leftMargin = dp(5);
        r.addView(b, lp);
        clickable(b, action);
        return b;
    }

    void actions(LinearLayout parent, String left, Runnable one, String right, Runnable two) {
        LinearLayout r = row(parent);
        margin(r, 6);
        if (left != null) button(r, left, CYAN, one);
        if (right != null) button(r, right, TEXT, two);
    }

    void entry(LinearLayout parent, String title, String sub, int color, Runnable action) {
        LinearLayout r = row(parent);
        pad(r, 0, 5, 0, 5);
        r.setMinimumHeight(dp(47));
        LinearLayout info = col();
        weighted(r, info);
        info.addView(text(title, 16, color, true));
        if (!sub.isEmpty()) label(info, sub, 13, DIM);
        if (action != null) {
            r.addView(text("›", 22, DIM, false));
            clickable(r, action);
            r.setContentDescription(title + " · " + sub);
        }
    }

    void rule(LinearLayout parent) {
        View v = new View(a);
        v.setBackgroundColor(GRID);
        parent.addView(v, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    CommandUi(CommandActivity a, String page, String subtitle, boolean demo) {
        this(a, page, subtitle, demo, a::go);
    }

    CommandUi(
            android.app.Activity a,
            String page,
            String subtitle,
            boolean demo,
            java.util.function.Consumer<String> navigate) {
        this.a = a;
        root = col();
        root.setBackgroundColor(BG);
        a.setContentView(root);
        LinearLayout bar = row(root);
        pad(bar, 17, 9, 17, 8);
        Glyph logo = new Glyph(a, 0, GREEN);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(27), dp(27)));
        TextView brand = text("DD POCKET", 14, TEXT, true);
        brand.setLetterSpacing(.13f);
        pad(brand, 8, 0, 0, 0);
        weighted(bar, brand);
        TextView version =
                text(
                        (demo ? "SIMULATED  /  " : "INTERNAL  /  ")
                                + BuildConfig.VERSION_NAME
                                        .substring(BuildConfig.VERSION_NAME.lastIndexOf('-') + 1)
                                        .toUpperCase(java.util.Locale.ROOT),
                        11,
                        demo ? AMBER : DIM,
                        true);
        version.setTypeface(Typeface.MONOSPACE);
        bar.addView(version);
        rule(root);
        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body = col();
        pad(body, 16, 12, 16, 16);
        scroll.addView(body);
        TextView h = text(page, 29, TEXT, true);
        h.setAccessibilityHeading(true);
        body.addView(h);
        subtitleView = label(body, subtitle, 14, DIM);
        rule(root);
        nav = row(root);
        nav.setGravity(Gravity.CENTER);
        int[] glyphs = {0, 1, 5, 2, 3, 4};
        for (int i = 0; i < TABS.length; i++) {
            String tab = TABS[i];
            boolean selected =
                    tab.equals(page)
                            || ((page.equals("LoRa survey") || page.equals("Radios"))
                                    && tab.equals("Surveys"));
            int ink = selected ? GREEN : DIM;
            LinearLayout item = col();
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(55));
            item.setSelected(selected);
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
            item.addView(
                    new Glyph(a, glyphs[i], ink), new LinearLayout.LayoutParams(dp(23), dp(23)));
            TextView name = text(tab, 12, ink, selected);
            name.setGravity(Gravity.CENTER);
            item.addView(name);
            pad(item, 0, 4, 0, 4);
            item.setContentDescription(tab + " tab");
            clickable(item, () -> navigate.accept(tab));
        }
    }

    void selectTab(String page) {
        for (int i = 0; i < TABS.length; i++) {
            LinearLayout item = (LinearLayout) nav.getChildAt(i);
            boolean selected = TABS[i].equals(page);
            if (item.isSelected() == selected) continue;
            item.setSelected(selected);
            int ink = selected ? GREEN : DIM;
            Glyph glyph = (Glyph) item.getChildAt(0);
            glyph.color = ink;
            glyph.invalidate();
            TextView label = (TextView) item.getChildAt(1);
            label.setTextColor(ink);
            label.setTypeface(
                    android.graphics.Typeface.create(
                            "sans-serif", selected ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    static final class Glyph extends View {
        final int type;
        int color;
        final Paint p = new Paint(1);

        Glyph(Context c, int type, int color) {
            super(c);
            this.type = type;
            this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth() / 24f, getHeight() / 24f);
            p.setColor(color);
            p.setStrokeWidth(1.5f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            switch (type) {
                case 0:
                    c.drawCircle(12, 12, 8.5f, p);
                    c.drawCircle(12, 12, 4, p);
                    c.drawLine(12, 12, 19, 5, p);
                    break;
                case 1:
                    c.drawCircle(12, 9, 2, p);
                    c.drawArc(5, 2, 19, 16, 140, 82, false, p);
                    c.drawArc(5, 2, 19, 16, -42, 82, false, p);
                    c.drawLine(12, 11, 8, 21, p);
                    c.drawLine(12, 11, 16, 21, p);
                    break;
                case 2:
                    Path m = new Path();
                    m.moveTo(2, 6);
                    m.lineTo(9, 3);
                    m.lineTo(15, 6);
                    m.lineTo(22, 3);
                    m.lineTo(22, 18);
                    m.lineTo(15, 21);
                    m.lineTo(9, 18);
                    m.lineTo(2, 21);
                    m.close();
                    c.drawPath(m, p);
                    c.drawLine(9, 3, 9, 18, p);
                    c.drawLine(15, 6, 15, 21, p);
                    break;
                case 3:
                    c.drawCircle(12, 12, 8.5f, p);
                    c.drawLine(12, 7, 12, 12, p);
                    c.drawLine(12, 12, 16, 14, p);
                    break;
                case 5:
                    c.drawRoundRect(2, 4, 22, 20, 2, 2, p);
                    c.drawCircle(8, 9, 2, p);
                    c.drawArc(4, 12, 12, 18, 185, 170, false, p);
                    c.drawLine(14, 12, 16, 14, p);
                    c.drawLine(16, 14, 20, 9, p);
                    break;
                default:
                    for (int i = 0; i < 3; i++) {
                        int y = 5 + i * 7, x = 7 + (i % 2) * 9;
                        c.drawLine(3, y, x - 2, y, p);
                        c.drawCircle(x, y, 2, p);
                        c.drawLine(x + 2, y, 21, y, p);
                    }
            }
            c.restore();
        }
    }
}
