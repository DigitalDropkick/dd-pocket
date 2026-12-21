package com.digitaldropkick.pocket;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.json.JSONException;
import org.json.JSONObject;

/** Inspect only the public primary type from Android-supplied WPS fragments.
 * No serial, credential or raw vendor payload is retained. */
final class ManagedProduct {
    private final ByteArrayOutputStream chunks=new ByteArrayOutputStream();
    private boolean seen, overflow;

    void vendor(byte[] value) {
        if (value.length<4 || ByteBuffer.wrap(value).getInt()!=0x0050f204) return;
        seen=true;
        if (chunks.size()+value.length-4>4096) {overflow=true;return;}
        chunks.write(value,4,value.length-4);
    }

    JSONObject result(boolean available) throws JSONException {
        if (!seen) return null;
        JSONObject out=new JSONObject().put("revision",WpsClaim.REVISION);
        if (!available || overflow) return out.put("state","incomplete");
        ByteBuffer buf=ByteBuffer.wrap(chunks.toByteArray());
        Long found=null;
        boolean conflict=false;
        while(buf.hasRemaining()) {
            if(buf.remaining()<4) return out.put("state","malformed");
            int field=buf.getShort()&65535, size=buf.getShort()&65535;
            if(size>buf.remaining() || (field==0x1054 && size!=8))return out.put("state","malformed");
            if(field==0x1054) {
                long value=buf.getLong();
                if(found!=null && found!=value)conflict=true;
                found=value;
            } else buf.position(buf.position()+size);
        }
        if(conflict)return out.put("state","conflict");
        if(found==null)return out.put("state","unavailable");
        int category=(int)(found>>>48), sub=(int)(found&65535);
        String label=WpsClaim.label(category,sub);
        if ((int)(found>>>16)!=0x0050f204 || label.isEmpty())return out.put("state","unknown");
        return out.put("state","reported").put("category",category).put("subtype",sub).put("label",label);
    }
}
