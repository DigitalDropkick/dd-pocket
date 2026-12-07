package com.digitaldropkick.pocket;
import java.util.*;
import java.io.*;
public class FinderArchiveCheck {
 public static void main(String[] args)throws Exception{
    Map<Integer,List<FinderSignal.Sample>> sessions=new LinkedHashMap<>();
    try(BufferedReader r=new BufferedReader(new InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8))){String l;while((l=r.readLine())!=null){
        String[] f=l.split(" ");sessions.computeIfAbsent(Integer.parseInt(f[0]),k->new ArrayList<>()).add(new FinderSignal.Sample(Long.parseLong(f[1]),Double.parseDouble(f[2])));
    }}
    int pairs=0,jumps=0,eligible=0,filtered=0,ticks=0,stable=0,stronger=0,weaker=0;
    for(List<FinderSignal.Sample> seq:sessions.values()){
        ArrayList<FinderSignal.Sample> window=new ArrayList<>(); FinderSignal.Sample prev=null;
        FinderSignal.Result before=null;int i=0;
        while(i<seq.size()){
            FinderSignal.Sample s=seq.get(i++);
            if(prev!=null&&s.at-prev.at<=1000){pairs++;if(Math.abs(s.dbm-prev.dbm)>=6)jumps++;}prev=s;
            window.add(s);long at=s.at;
            window.removeIf(x->x.at<at-60000);
            FinderSignal.Result v=FinderSignal.at(RfEvidence.BLE,window,at,at-60000);
            if(before!=null&&v.reliable()&&before.reliable()&&at-before.last<=1000){eligible++;if(Math.abs(v.fast-before.fast)>=6)filtered++;}
            if(v.reliable()){ticks++;if(v.state==FinderSignal.State.STABLE)stable++;else if(v.state==FinderSignal.State.STRONGER)stronger++;else weaker++;}
            before=v;
        }
    }
    System.out.printf("raw <=1s pairs %d, raw jumps >=6dB %d; paired reliable Finder updates %d, smoothed jumps >=6dB %d; reliable updates %d (stable %d, stronger %d, weaker %d)%n",pairs,jumps,eligible,filtered,ticks,stable,stronger,weaker);
 }
}
