package com.digitaldropkick.pocket;

import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

/** Only dashboard-selected summaries and the existing BLE archive enter this library. */
final class LocalReports {
    private final Path root;
    LocalReports(Path files){root=files;}
    Path folder(boolean ble){return root.resolve(ble?"ble-surveys":"report-library");}
    static JSONObject read(Path p,boolean ble)throws Exception{
        try(InputStream in=Files.newInputStream(p)){return read(in,ble);}
    }
    static JSONObject read(InputStream in,boolean ble)throws Exception{
        return ble?new JSONObject(new String(BleArchive.read(in),StandardCharsets.UTF_8)):DashboardActivity.readObject(in);
    }
    Path save(JSONObject j)throws Exception{
        String schema=j.optString("schema");
        if(ReportModel.ble(schema))return new BleArchive(folder(true)).save(j);
        String kind=ReportModel.kind(j);
        ReportModel.from(j);
        byte[] bytes=j.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>1024*1024)throw new DashboardActivity.ReportTooLarge();
        StringBuilder digest=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))digest.append(String.format(Locale.ROOT,"%02x",b&255));
        Path p=folder(false).resolve(kind.replace(' ','-')+"_"+digest+".json");
        if(!Files.exists(p))BleArchive.writeAtomic(p,bytes);
        return p;
    }
    static String name(Path p){
        String n=p.getFileName().toString();
        if(n.contains("_"))return n.substring(0,n.lastIndexOf('_')).replace('-',' ');
        return n.endsWith(".pending")?"Unfinished BLE session":"Bluetooth survey";
    }
    static long date(Path p){
        String n=p.getFileName().toString();
        try{
            if(!n.contains("_"))return Long.parseLong(n.substring(0,n.indexOf('-')));
            return Files.getLastModifiedTime(p).toMillis();
        }catch(Exception e){return 0;}
    }
    List<Path> list(boolean bleOnly)throws IOException{
        List<Path> files=new ArrayList<>();
        for(boolean ble:new boolean[]{true,false}){
            if(bleOnly&&!ble||!Files.isDirectory(folder(ble)))continue;
            try(Stream<Path> s=Files.list(folder(ble))){
                s.filter(p->p.getFileName().toString().matches(ble?"[0-9]+-[A-Fa-f0-9-]+\\.(json|pending)":"[A-Za-z-]+_[a-f0-9]{64}\\.json"))
                    .forEach(files::add);
            }
        }
        files.sort(Comparator.comparingLong(LocalReports::date).reversed().thenComparing(Path::toString));return files;
    }
    Path resolve(String file,boolean ble)throws IOException{
        if(file==null||!file.matches(ble?"[0-9]+-[A-Fa-f0-9-]+\\.(json|pending)":"[A-Za-z-]+_[a-f0-9]{64}\\.json"))
            throw new IOException("Invalid archive entry");
        return folder(ble).resolve(file);
    }
    String latestBle(List<Path> files){
        for(Path p:files){
            if(!p.getParent().equals(folder(true))||!p.toString().endsWith(".json"))continue;
            try{
                JSONObject j=read(p,true);BleArchive.Summary s=new BleArchive.Summary(j);
                if(s.addresses>0&&s.outcome.equals("completed"))
                    return ReportModel.timestamp(j.getString("ended_utc"))+" · "+s.addresses+(s.addresses==1?" address":" addresses")+" · "+s.samples+(s.samples==1?" sample":" samples")+(s.limited?" · partial coverage":"");
            }catch(Exception ignored){/* An unreadable entry cannot establish a successful measurement. */}
        }
        return "";
    }
}
