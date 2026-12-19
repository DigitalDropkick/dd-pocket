package com.digitaldropkick.pocket;

import android.os.Bundle;
import android.text.*;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.*;

final class ObservationList {
    private static final int PAGE=20;
    final EditText query;
    final Spinner filter, sort;
    private final PocketUi ui;
    private final List<ReportModel.Row> source;
    private final TextView count;
    private final LinearLayout results, pager;
    private int page;
    ObservationList(PocketUi ui,LinearLayout parent,List<ReportModel.Row> source,Bundle state){
        this.ui=ui;this.source=source;
        LinearLayout controls=ui.panel(parent);
        query=new EditText(ui.app);query.setSingleLine();query.setHint("Search observations");query.setContentDescription("Search observations");
        query.setTextSize(16);query.setMinHeight(ui.dp(48));query.setImeOptions(EditorInfo.IME_ACTION_DONE);controls.addView(query);
        Set<String> categories=new LinkedHashSet<>();categories.add("All");
        for(ReportModel.Row r:source)categories.add(r.category);
        LinearLayout bar=ui.row();controls.addView(bar);
        LinearLayout left=ui.column(),right=ui.column();
        bar.addView(left,new LinearLayout.LayoutParams(0,-2,1));bar.addView(right,new LinearLayout.LayoutParams(0,-2,1));
        ui.info(left,"Filter");ui.info(right,"Sort");
        filter=ui.options(left,"Filter evidence",categories.toArray(new String[0]),0);
        sort=ui.options(right,"Sort observations",new String[]{"Report order","Name","Samples"},0);
        count=ui.text("",13,PocketUi.MUTED,false);ui.pad(count,0,9,0,7);parent.addView(count);
        results=ui.column();parent.addView(results);pager=ui.column();parent.addView(pager);
        if(state!=null){
            query.setText(state.getString("query",""));filter.setSelection(Math.min(state.getInt("filter"),categories.size()-1));sort.setSelection(state.getInt("sort"));page=state.getInt("page");
        }
        final AdapterView.OnItemSelectedListener choice=new AdapterView.OnItemSelectedListener(){
            String lastFilter=selection(filter), lastSort=selection(sort);
            public void onNothingSelected(AdapterView<?> p){}
            public void onItemSelected(AdapterView<?> p,View v,int i,long id){
                String f=selection(filter),s=selection(sort);
                if(!lastFilter.equals(f)||!lastSort.equals(s)){lastFilter=f;lastSort=s;page=0;draw();}
            }
        };
        filter.setOnItemSelectedListener(choice);sort.setOnItemSelectedListener(choice);
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){page=0;draw();}
            public void afterTextChanged(Editable s){}
        });
        draw();
    }
    private static String selection(Spinner s){return String.valueOf(s.getSelectedItem());}
    void save(Bundle b){b.putString("query",query.getText().toString());b.putInt("filter",filter.getSelectedItemPosition());b.putInt("sort",sort.getSelectedItemPosition());b.putInt("page",page);}
    private void draw(){
        List<ReportModel.Row> rows=ReportModel.select(source,query.getText().toString(),selection(filter),selection(sort));
        page=Math.min(page,Math.max(0,(rows.size()-1)/PAGE));int start=page*PAGE,end=Math.min(rows.size(),start+PAGE);
        count.setText(rows.isEmpty()?(source.isEmpty()?"No records in this report.":"No matching records"):(start+1)+"–"+end+" of "+rows.size()+" records");
        results.removeAllViews();pager.removeAllViews();
        for(int i=start;i<end;i++){
            ReportModel.Row r=rows.get(i);LinearLayout card=ui.panel(results);
            boolean caution=r.category.equals(ReportModel.LIMIT);
            LinearLayout header=ui.row();card.addView(header);
            TextView category=ui.text(r.category,12,caution?PocketUi.AMBER:PocketUi.ACCENT,true);
            header.addView(category,new LinearLayout.LayoutParams(0,-2,1));
            String more=r.detail.contains("Why this label?")?"Why this label?":"Show details";
            TextView disclosure=ui.text(more,12,PocketUi.MUTED,false);header.addView(disclosure);
            TextView title=ui.text(r.title,17,PocketUi.INK,true);card.addView(title);ui.info(card,r.summary);
            TextView details=ui.text(r.detail,14,PocketUi.INK,false);ui.pad(details,0,9,0,0);details.setTextIsSelectable(true);
            card.addView(details);details.setVisibility(View.GONE);
            LinearLayout actions = ui.column();
            if (WifiRoles.unicast(r.bssid)) {
                card.addView(actions);
                if (r.captureKey.matches("[0-9a-f]{32}"))
                    ui.button(actions,"Inspect original frames",false,()->SavedResultsActivity.frames(ui.app,r.bssid,r.captureKey,r.offset));
                if (!r.inHistory) ui.button(actions,"Analyze BSSID history",false,()->SavedResultsActivity.bssid(ui.app,r.bssid));
                if (WifiRoles.supported(r.bssid,r.mhz)) ui.button(actions,"Listen on this channel",false,()->WifiRoles.listen(ui.app,r.bssid,r.mhz,0));
            }
            actions.setVisibility(View.GONE);
            Runnable toggle=()->{
                android.view.inputmethod.InputMethodManager ime=ui.app.getSystemService(android.view.inputmethod.InputMethodManager.class);
                if(ime!=null)ime.hideSoftInputFromWindow(query.getWindowToken(),0);
                query.clearFocus();
                boolean open=details.getVisibility()!=View.VISIBLE;details.setVisibility(open?View.VISIBLE:View.GONE);actions.setVisibility(open?View.VISIBLE:View.GONE);
                if(open)details.post(()->details.requestRectangleOnScreen(new android.graphics.Rect(0,0,details.getWidth(),details.getHeight()),true));
                disclosure.setText(open?"Hide details":more);card.setStateDescription(open?"Expanded":"Collapsed");};
            card.setStateDescription("Collapsed");ui.touch(card,PocketUi.PANEL,PocketUi.LINE,toggle);ui.pad(card,14,10,14,10);
            ui.gap(results,6);
        }
        if(page>0)ui.button(pager,"Previous 20",false,()->move(-1));
        if(end<rows.size())ui.button(pager,"Next 20",false,()->move(1));
    }
    private void move(int delta){page+=delta;draw();count.post(()->{int[] a=new int[2],b=new int[2];count.getLocationOnScreen(a);ui.scroll.getLocationOnScreen(b);ui.scroll.scrollBy(0,a[1]-b[1]);});}
}
