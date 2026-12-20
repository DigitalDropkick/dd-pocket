package com.digitaldropkick.pocket;

import com.digitaldropkick.radio.BroadcastFacts;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** JVM-only streaming test adapter. Output is limited to catalog codes and offsets. */
public final class ReplayParity {
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
        for (String line; (line=in.readLine())!=null;) {
            try {
                JSONObject r = new JSONObject(line);
                JSONObject ms = r.optJSONObject("measurement");
                JSONObject raw = ms == null ? null : ms.optJSONObject("retained_original");
                String source = r.optString("source");
                String kind = raw == null ? (ms==null?"":ms.optString("class"))
                        : raw.optString("class");
                if (kind.isEmpty()) kind=r.optString("event_type");
                if (BroadcastFacts.supported(source,kind))
                    out.write(BroadcastFacts.from(raw,source,kind).json().toString());
                else out.write("null");
                out.newLine();
            } catch (RuntimeException error) {
                throw new IOException("Invalid local replay input");
            }
        }
        out.flush();
    }
}
