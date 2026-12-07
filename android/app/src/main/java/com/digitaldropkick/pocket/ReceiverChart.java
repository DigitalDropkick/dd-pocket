package com.digitaldropkick.pocket;

import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** Measured RSSI in ten-second bins. Gaps are left unpainted. */
final class ReceiverChart extends View {
    static final int COUNT=30;
    static final long STEP=10000;
    static final String[] SOURCES={RfEvidence.BLE,PhoneBluetooth.CLASSIC,RfEvidence.WIFI,RfEvidence.NATIVE,RfEvidence.LORA};
    static final int[] COLORS={0xffc29aff,0xffffa8db,0xff65d8ff,0xff659bff,0xff61e4ad};
    static final class Bin {
        int rows,n;
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY,sum;
        void add(double value,boolean valid){rows++;if(valid){n++;low=Math.min(low,value);high=Math.max(high,value);sum+=value;}}
    }
    static void measure(Map<String,Bin[]> bins,String src,long now,long t,double signal){
        long elapsed=now-t;if(elapsed<0||elapsed>COUNT*STEP)return;
        int i=COUNT-1-Math.min(COUNT-1,(int)(elapsed/STEP));
        Bin[] series=bins.computeIfAbsent(src,k->new Bin[COUNT]);
        if(series[i]==null)series[i]=new Bin();
        series[i].add(signal,RfEvidence.signal(src,signal));
    }
    private EnvironmentState state;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PocketUi ui;
    private final Consumer<String> pick;
    ReceiverChart(Activity a,PocketUi ui,Consumer<String> pick){super(a);this.ui=ui;this.pick=pick;setFocusable(true);}
    void data(EnvironmentState s){state=s;invalidate();}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        float d=getResources().getDisplayMetrics().density;
        float fs=13*getResources().getDisplayMetrics().scaledDensity;
        float row=(getHeight()-30*d)/SOURCES.length;
        float left=50*d,right=getWidth()-12*d;
        paint.setTypeface(Typeface.create(Typeface.MONOSPACE,Typeface.NORMAL));paint.setTextSize(fs);
        for(int j=0;j<SOURCES.length;j++){
            String src=SOURCES[j];float top=row*j+3*d,base=top+row-8*d;
            float chartTop=top+fs+8*d;
            paint.setColor(COLORS[j]);c.drawText(src,8*d,top+fs,paint);
            paint.setColor(PocketUi.MUTED);paint.setTextSize(fs*.8f);
            c.drawText("−30",3*d,chartTop+fs*.8f,paint);c.drawText("−120",3*d,base,paint);paint.setTextSize(fs);
            paint.setColor(PocketUi.LINE);c.drawLine(left,chartTop,right,chartTop,paint);c.drawLine(left,base,right,base,paint);
            Bin[] values=state==null?null:state.signalBins.get(src);
            if(values==null)continue;
            float width=(right-left)/COUNT;
            for(int i=0;i<COUNT;i++){
                Bin b=values[i];if(b==null||b.n==0)continue;
                float x=left+(i+.5f)*width;
                float hi=y(b.high,chartTop,base),lo=y(b.low,chartTop,base),mean=y(b.sum/b.n,chartTop,base);
                paint.setColor(COLORS[j]);paint.setAlpha(105);paint.setStrokeWidth(Math.max(2*d,width*.43f));
                c.drawLine(x,hi,x,lo,paint);paint.setAlpha(255);c.drawCircle(x,mean,2.2f*d,paint);paint.setStrokeWidth(d);
            }
        }
        paint.setColor(PocketUi.MUTED);paint.setTextSize(fs);c.drawText("−5 min",left,getHeight()-4*d,paint);
        c.drawText("window end",Math.max(left,getWidth()-paint.measureText("window end")-10*d),getHeight()-4*d,paint);
    }
    private float y(double dbm,float top,float bottom){return (float)(bottom-(bottom-top)*Math.max(0,Math.min(1,(dbm+120)/90)));}
    @Override public boolean onTouchEvent(android.view.MotionEvent e){
        if(e.getAction()==MotionEvent.ACTION_UP){
            performClick();int i=(int)(e.getY()/((getHeight()-ui.dp(30))/(float)SOURCES.length));
            if(i>=0&&i<SOURCES.length)pick.accept(SOURCES[i]);
        }return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
