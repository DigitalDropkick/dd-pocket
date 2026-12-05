package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Small native view toolkit shared by the dashboard, collection and report screens. */
final class PocketUi {
    static final int BG=0xff10171c, PANEL=0xff1a252c, LINE=0xff35444c, INK=0xffedf3f4,
        MUTED=0xffb0c1c7, ACCENT=0xff78e4c2, AMBER=0xffffc57e, GREEN=0xff193a33;
    final Activity app;
    final LinearLayout root, body;
    final ScrollView scroll;
    final TextView title;
    PocketUi(Activity app, String heading, Runnable back) {
        this.app=app;
        root=column(); root.setBackgroundColor(BG);
        LinearLayout bar=row(); pad(bar,18,3,18,3); bar.setGravity(Gravity.CENTER_VERTICAL); root.addView(bar);
        LinearLayout mark=row(); mark.setGravity(Gravity.CENTER_VERTICAL); pad(mark,0,0,8,0); bar.addView(mark);
        for(int height:new int[]{7,15,11}) {
            View tick=new View(app); tick.setBackground(shape(ACCENT,2,0));
            LinearLayout.LayoutParams dims=new LinearLayout.LayoutParams(dp(3),dp(height)); dims.rightMargin=dp(2); mark.addView(tick,dims);
        }
        TextView brand=text("DD  POCKET",13,INK,true); brand.setLetterSpacing(.12f); brand.setMinHeight(dp(48));
        brand.setGravity(Gravity.CENTER_VERTICAL); bar.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        if(back!=null) bar.addView(action("‹  Back",false,back));
        else { TextView internal=text("INTERNAL",11,MUTED,true); internal.setLetterSpacing(.11f); bar.addView(internal); }
        divider(root);
        scroll=new ScrollView(app); scroll.setFillViewport(false);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); body=column(); pad(body,18,12,18,24); scroll.addView(body);
        title=text(heading,32,INK,true); title.setAccessibilityHeading(true); body.addView(title); gap(body,10);
        app.setContentView(root);
    }
    PocketUi(Activity app, CommandUi shell) {
        this.app=app; root=shell.root; body=shell.body; scroll=shell.scroll;
        title=(TextView)body.getChildAt(0);
    }
    int dp(int n){return Math.round(app.getResources().getDisplayMetrics().density*n);}
    void pad(View v,int l,int t,int r,int b){v.setPadding(dp(l),dp(t),dp(r),dp(b));}
    LinearLayout column(){LinearLayout l=new LinearLayout(app);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){return new LinearLayout(app);}
    GradientDrawable shape(int color,int radius,int edge){
        GradientDrawable s=new GradientDrawable();s.setColor(color);s.setCornerRadius(dp(radius));if(edge!=0)s.setStroke(dp(1),edge);return s;
    }
    void touch(View v,int color,int edge,Runnable action){
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x406fe3c0),shape(color,10,edge),null));
        v.setOnClickListener(w->action.run()); v.setFocusable(true);
    }
    TextView text(String value,int sp,int color,boolean strong){
        TextView v=new TextView(app);v.setText(value);v.setTextSize(sp);v.setTextColor(color);
        if(strong)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return v;
    }
    TextView info(LinearLayout p,String message){TextView v=text(message,14,MUTED,false);p.addView(v);return v;}
    void gap(LinearLayout p,int size){p.addView(new View(app),1,dp(size));}
    void divider(LinearLayout p){View v=new View(app);v.setBackgroundColor(LINE);p.addView(v,-1,dp(1));}
    void section(LinearLayout p,String value){
        TextView h=text(value,17,INK,true);h.setAccessibilityHeading(true);pad(h,0,14,0,7);p.addView(h);
    }
    LinearLayout panel(LinearLayout p){
        LinearLayout card=column();card.setBackground(shape(PANEL,12,LINE));pad(card,14,12,14,12);p.addView(card);return card;
    }
    Button action(String value,boolean primary,Runnable click){
        Button b=new Button(app,null,android.R.attr.borderlessButtonStyle);b.setText(value);b.setTextSize(15);
        b.setAllCaps(false);b.setLetterSpacing(0);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setMinWidth(0);
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?BG:ACCENT}));
        touch(b,primary?ACCENT:PANEL,primary?0:LINE,click);pad(b,12,6,12,6);return b;
    }
    Button button(LinearLayout p,String value,boolean primary,Runnable click){Button b=action(value,primary,click);p.addView(b);gap(p,6);return b;}
    void tile(LinearLayout p,String title,String hint,Runnable click){
        LinearLayout line=row();touch(line,PANEL,LINE,click);line.setGravity(Gravity.CENTER_VERTICAL);pad(line,14,10,14,10);line.setMinimumHeight(dp(56));
        LinearLayout labels=column();labels.addView(text(title,17,INK,true));if(!hint.isEmpty())labels.addView(text(hint,13,MUTED,false));
        line.addView(labels,new LinearLayout.LayoutParams(0,-2,1));line.addView(text("›",22,ACCENT,true));p.addView(line);gap(p,6);
    }
    void pair(LinearLayout p,String a,Runnable first,String b,Runnable second){
        LinearLayout line=row();p.addView(line);
        line.addView(action(a,false,first),new LinearLayout.LayoutParams(0,-2,1));line.addView(new View(app),dp(7),1);
        line.addView(action(b,false,second),new LinearLayout.LayoutParams(0,-2,1));gap(p,6);
    }
    Spinner options(LinearLayout p,String name,String[] items,int index){
        Spinner v=new Spinner(app);v.setContentDescription(name);v.setMinimumHeight(dp(48));
        ArrayAdapter<String> values=new ArrayAdapter<>(app,android.R.layout.simple_spinner_item,items);
        values.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);v.setAdapter(values);v.setSelection(index);p.addView(v);return v;
    }
}
