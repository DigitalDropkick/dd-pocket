package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.*;

/** Elapsed horizontal positions. Never draw a line across a pause or stale interval. */
final class TrendPlot extends View {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float scale;
    private SignalTrend trend;
    TrendPlot(Context c) {
        super(c);
        scale=getResources().getDisplayMetrics().density;
        pen.setTextSize(11*getResources().getDisplayMetrics().scaledDensity);
    }
    void show(SignalTrend v) {
        trend=v;
        setContentDescription("Six-minute signal trend in dBm. "+v.total.text()+". "+v.breaks.size()+" gaps.");
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (trend==null) return;
        float left=pen.measureText("−120 ")+2*scale, right=getWidth()-6*scale;
        float top=pen.getTextSize()+scale, bottom=getHeight()-2*pen.getTextSize();
        if (right<=left || bottom<=top) return;
        float low=-110, high=-30;
        if (trend.total.n>0) {
            low=Math.min(low,trend.total.min-4);
            high=Math.max(high,trend.total.max+4);
        }
        float unit=(bottom-top)/(high-low), dt=(right-left)/SignalTrend.SPAN;
        pen.setStrokeWidth(scale);
        pen.setTextAlign(Paint.Align.RIGHT);
        for (int v=-100;v<=-40;v+=20) {
            float y=bottom-(v-low)*unit;
            pen.setColor(0xff354354); canvas.drawLine(left,y,right,y,pen);
            pen.setColor(0xffbdd0db); canvas.drawText(String.valueOf(v),left-4*scale,y+scale*4,pen);
        }
        SimpleDateFormat clock=new SimpleDateFormat("HH:mm:ss",Locale.US);
        long start=trend.end-SignalTrend.SPAN;
        canvas.drawText(clock.format(new Date(trend.end)),right,getHeight()-scale*3,pen);
        pen.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(clock.format(new Date(start)),left,getHeight()-scale*3,pen);
        for (SignalTrend.Mark m:trend.marks) {
            float x=left+(m.t-start)*dt;
            pen.setColor(m.gap?0xaaf7b954:0x606988a7);
            if(x>=left && x<=right) canvas.drawLine(x,top,x,bottom,pen);
        }
        float lastX=0,lastY=Float.NaN;
        int b=0;
        for(int i=0;i<trend.points.size();i++) {
            SignalTrend.Point pt=trend.points.get(i);
            float x=left+(pt.t-start)*dt;
            if (b<trend.breaks.size() && trend.breaks.get(b)==i) {lastY=Float.NaN;b++;}
            pen.setColor(0xb48ab6ff);
            canvas.drawCircle(x,bottom-(pt.dbm-low)*unit,2*scale,pen);
            float y=bottom-(trend.rolling.get(i).floatValue()-low)*unit;
            if(Float.isFinite(y)) {
                pen.setColor(0xff4ae2b0);pen.setStrokeWidth(2*scale);
                if (Float.isFinite(lastY)) canvas.drawLine(lastX,lastY,x,y,pen);
                else canvas.drawCircle(x,y,2*scale,pen);
            }
            lastX=x;lastY=y;
        }
    }
}
