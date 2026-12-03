package com.digitaldropkick.pocket;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

final class BleArchive {
    static final int LIMIT = 16 * 1024 * 1024;
    private final Path folder;
    BleArchive(Path folder) { this.folder = folder; }

    static final class Summary {
        final String start, outcome;
        final int addresses;
        final boolean limited;
        long samples, incomplete, knownCompleteness, bonded, unknownBonds;
        double weighted;
        int min = 20, max = -127;
        Summary(JSONObject report) throws Exception {
            String schema = report.getString("schema");
            if (!schema.equals("dd-pocket-ble-v1") && !schema.equals("dd-pocket-ble-v2"))
                throw new IOException("Unsupported BLE schema");
            start = report.getString("started_utc");
            Instant first = Instant.parse(start);
            if (Instant.parse(report.getString("ended_utc")).isBefore(first)) throw new IOException("Reversed collection times");
            outcome = report.getString("outcome");
            if (!outcome.matches("[a-z0-9_]{1,64}")) throw new IOException("Invalid scan outcome");
            Object truncation = report.get("truncated");
            if (!(truncation instanceof Boolean)) throw new IOException("Missing coverage flag");
            limited = (boolean) truncation;
            JSONArray rows = report.getJSONArray("observations");
            addresses = rows.length();
            if (addresses > 4096) throw new IOException("Address limit exceeded");
            Set<String> seen = new HashSet<>();
            for (int n=0; n<addresses; n++) {
                JSONObject r = rows.getJSONObject(n);
                String address = r.getString("address").toUpperCase(Locale.ROOT);
                if (!address.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}") || !seen.add(address))
                    throw new IOException("Invalid or duplicate observed address");
                int count=integer(r,"samples",1,Integer.MAX_VALUE);
                int lo=integer(r,"rssi_min",-127,20), hi=integer(r,"rssi_max",lo,20);
                Object value = r.get("rssi_avg");
                if (!(value instanceof Number)) throw new IOException("Invalid RSSI");
                double avg=((Number)value).doubleValue();
                if (!Double.isFinite(avg) || avg < lo || avg > hi) throw new IOException("Inconsistent RSSI");
                weighted += avg*count; samples+=count; min=Math.min(min,lo); max=Math.max(max,hi);
                if (!r.isNull("incomplete_data_samples")) {
                    incomplete+=integer(r,"incomplete_data_samples",0,count); knownCompleteness+=count;
                }
                if (r.isNull("local_bond_state")) unknownBonds++;
                else if (integer(r,"local_bond_state",10,12)==12) bonded++;
            }
        }
        private static int integer(JSONObject r,String key,int lo,int hi) throws Exception {
            Object v=r.get(key);
            if (!(v instanceof Integer || v instanceof Long)) throw new IOException("Missing integer " + key);
            long n=((Number)v).longValue();
            if (n<lo || n>hi) throw new IOException("Out of range " + key);
            return (int)n;
        }
        String text() {
            String signal=samples==0 ? "Insufficient observations" : String.format(Locale.US,
                    "RSSI min / weighted mean / max: %d / %.1f / %d dBm",min,weighted/samples,max);
            return start+" | "+outcome+(limited?" | partial coverage":"")+"\n"+addresses+" observed addresses, "+
                samples+" samples\n"+signal+"\nIncomplete: "+incomplete+" of "+knownCompleteness+
                " samples with known data status\nLocally bonded: "+bonded+" | bond unknown: "+unknownBonds;
        }
    }

    static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] chunk=new byte[8192];
        int n;
        while ((n=input.read(chunk))!=-1) {
            if (n>LIMIT-out.size()) throw new IOException("BLE report exceeds 16 MiB");
            out.write(chunk,0,n);
        }
        return out.toByteArray();
    }

    static void writeAtomic(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp=Files.createTempFile(file.getParent(),"writing-",".tmp");
        try {
            try (FileOutputStream out=new FileOutputStream(tmp.toFile())) {
                out.write(data); out.getFD().sync();
            }
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    Path save(JSONObject report) throws Exception {
        Summary checked=new Summary(report);
        byte[] data=report.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length>LIMIT) throw new IOException("BLE report exceeds 16 MiB");
        StringBuilder digest=new StringBuilder();
        for (byte b:MessageDigest.getInstance("SHA-256").digest(data)) digest.append(String.format(Locale.US,"%02x",b&255));
        Path file=folder.resolve(Instant.parse(checked.start).toEpochMilli()+"-"+digest+".json");
        if (!Files.exists(file)) writeAtomic(file,data);
        return file;
    }
    // Each pending session has its own marker, including after process death. Never replace a prior session.
    Path begin(String started, long duration) throws Exception {
        Path p=folder.resolve(Instant.parse(started).toEpochMilli()+"-"+UUID.randomUUID()+".pending");
        writeAtomic(p,(started+" | requested "+duration+" s | interrupted before final save; sample count unknown")
            .getBytes(StandardCharsets.UTF_8));
        return p;
    }
    List<Path> recent(int offset) throws IOException {
        if (!Files.isDirectory(folder)) return Collections.emptyList();
        try (Stream<Path> files=Files.list(folder)) {
            return files.filter(p->p.toString().endsWith(".json")||p.toString().endsWith(".pending"))
                .sorted(Comparator.reverseOrder()).skip(offset).limit(25).collect(java.util.stream.Collectors.toList());
        }
    }
}
