package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Android separates the little-endian company identifier from the manufacturer bytes. */
final class AppleFields {
    static String describe(JSONObject reading) {
        JSONObject meta = reading.optJSONObject("metadata");
        JSONArray companies = meta == null ? null : meta.optJSONArray("companies");
        if (companies == null) return "Manufacturer data unavailable";
        List<String> fields = new ArrayList<>();
        for (int i=0;i<companies.length();i++) {
            JSONObject c=companies.optJSONObject(i);
            if (c!=null && c.optInt("id",-1)==0x004c)
                fields.add(parse(c.optString("hex","")));
        }
        if (fields.isEmpty()) return "No Apple company field reported";
        return "Apple · company 0x004C"+(meta.optBoolean("truncated")?" · record truncated":"")
                +"\n"+String.join("\n",fields)
                +"\nFormat evidence only. Identity, ownership and tracking state unknown.";
    }

    static String parse(String hex) {
        if(hex.isEmpty()) return "Payload unavailable";
        if(hex.length()>3300 || hex.length()%2!=0 || !hex.matches("[a-fA-F0-9]+"))
            return "Malformed manufacturer hex";
        byte[] b=new byte[hex.length()/2];
        for(int i=0;i<b.length;i++) b[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
        List<String> out=new ArrayList<>();
        for(int i=0;i<b.length;) {
            if(b.length-i<2) { out.add("Truncated header · "+hex.substring(i*2)); break; }
            int type=b[i++]&255, n=b[i++]&255;
            String prefix=String.format(Locale.ROOT,"%02X %02X",type,n);
            if(n>b.length-i) {
                out.add(prefix+" · truncated · "+(b.length-i)+"/"+n+" bytes");
                break;
            }
            String label="Unknown format";
            if(type==7 && n==25) {
                label="Proximity pairing";
                int model=(b[i+1]&255)|((b[i+2]&255)<<8);
                prefix+=String.format(Locale.ROOT," %02X %02X %02X",b[i],b[i+1],b[i+2]);
                label+=String.format(Locale.ROOT," · model 0x%04X",model);
                if(model==0x2010 && b[i]==1) label+=" · likely Beats Flex (model inference)";
                else label+=" · model unverified";
            } else if(type==16 && n>=2) label="Nearby Info";
            else if(type==18 && n==2) label="Find My · short";
            else if(type==18 && n==25) label="Find My · long";
            else if(type==7 || type==16 || type==18) label="Unknown length for type";
            out.add(prefix+" · "+label+" · complete field");
            i+=n;
        }
        return String.join("\n",out);
    }
}
