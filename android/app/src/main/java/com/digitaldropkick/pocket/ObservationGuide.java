package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.widget.*;
import java.util.*;
import org.json.*;

/** The field path and original value stay together, including on older and unknown schemas. */
final class ObservationGuide {
    static String meaning(String key) {
        switch (key) {
            case "wifi_elements": return "All supplied Android information-element buffers, in order. Android can omit radio fields.";
            case "timestamp_ns": case "timestamp_us": return "Original measurement clock since boot in nanoseconds or microseconds as labeled.";
            case "rtt_responder": return "The scan reported ranging support. Pocket made no ranging request.";
            case "record_available": return "Android supplied a readable Bluetooth LE ScanRecord for this callback. A false value means metadata was unavailable here. Survey recording and file saving have their own status.";
            case "screen_off": return "Whether the receiving handset was non-interactive when Pocket handled the advertisement. False means interactive on current collectors. Older foreground collectors always wrote false.";
            case "record": return "In survey exports this contains the original row inside the export wrapper. Check the session outcome to see what was saved.";
            case "src": return "Receiver that produced this observation.";
            case "class": return "How the collector classified the observation. Cached, local and historical reports have different meanings from fresh reception.";
            case "addr": case "radio_addr": return "Identity reported by this radio protocol. A Wi-Fi scan lists an access-point BSSID. Bluetooth addresses can rotate.";
            case "identity": return "Local grouping key for observations of the same radio identity.";
            case "address_type": return "Bluetooth address type when exposed by Android. Many Android 13 callbacks omit this.";
            case "name": return "Name or fallback label reported by this collector.";
            case "asset_name": case "asset_id": return "Name or local identifier from the equipment registry.";
            case "registry_confidence": return "Evidence level for the identity's assignment to physical equipment.";
            case "review_status": return "Pocket's comparison with the registry, site expectations and previously saved observations.";
            case "key": case "k": return "Source-scoped key used to recognize a repeat of this same record.";
            case "session": case "sid": return "Identifier for the collection session or temporary observation stream.";
            case "at": case "t": return "Measurement time in Unix milliseconds on the normalized observation.";
            case "first": case "last": return "Earliest or latest measurement time in the displayed observation window, in Unix milliseconds.";
            case "time": return "Source time. Receiver GPS fixes and Meshtastic journals use Unix seconds.";
            case "received_at": case "rx_time": return "Reception timestamp reported by the producer. Meshtastic rx_time is Unix seconds.";
            case "platform_rssi": case "rssi": case "rssi_avg": case "plot_rssi": return "Received signal strength in dBm. A less negative reading is stronger. plot_rssi is smoothed for display. Walls, power and antennas affect this value.";
            case "snr": return "Signal-to-noise ratio on the receiving radio link, in dB. A relayed packet can have a different final transmitter.";
            case "samples": return "Measurements represented by this observation. An aggregated beacon row can represent several samples.";
            case "window_samples": return "Number of measured rows in this receiver and identity's display window.";
            case "mhz": case "frequency_mhz": return "Radio frequency in MHz.";
            case "channel": return "Channel reported or derived from the measured frequency.";
            case "ssid": return "Advertised Wi-Fi network name. It can be hidden or unavailable.";
            case "bssid": return "Address of the individual Wi-Fi access-point interface.";
            case "capabilities": case "security": return "Capabilities or security modes announced by the access point.";
            case "advertisement": return "Public information elements decoded from a beacon or an already-transmitted probe response.";
            case "wps_product": return "Manufacturer, model and device category claimed by the transmitter when provided.";
            case "address_allocation": return "Offline IEEE address block lookup. Its registered organization is a supplier clue, not a verified product brand.";
            case "element_ids": return "Numeric information elements present in this frame. The retained original supports later decoders.";
            case "channel_evidence": case "advertised_primary_channel": return "Primary channel claimed in broadcast elements, independently of the listening frequency.";
            case "information_elements_complete": return "Whether capture covered the full frame and its element lengths were readable.";
            case "wifi_standard": case "standard": return "Wi-Fi generation reported by the Android scan.";
            case "bonded": return "Android reported an existing saved pairing on this handset when checked.";
            case "connectable": return "Android says this advertisement supports a connection. Pocket only observed it.";
            case "advertised_tx_dbm": case "tx_dbm": case "tx_power_dbm": return "Transmit power in dBm if reported. It is separate from the signal strength received by the recording handset.";
            case "site_expected": return "Whether the operator included this exact identity in the selected site reference.";
            case "relationship": case "label": return "Operator-supplied familiarity or display label for this identity.";
            case "min": case "max": case "avg": return "Summary of received signal measurements in this window, in dBm.";
            case "first_seen": case "last_seen": return "First or last observation time reported in this source record.";
            case "raw_ref": return "Reference to the original retained evidence for this measurement.";
            case "noise_dbm": return "Noise level reported by the receiver in dBm when available.";
            case "ssid_state": return "Whether the network name was available in the Android scan result.";
            case "scan_batch_ms": return "Time in Unix milliseconds at which Pocket processed this Wi-Fi result batch.";
            case "measurement_scope": case "coordinate_role": case "address_role": return "Which link, location or interface this value describes.";
            case "survey": return "Identifier of the survey that produced the evidence.";
            case "metadata": return "Additional fields exposed by the radio or its platform decoder.";
            case "raw_bytes": return "Number of bytes Android supplied in the advertisement.";
            case "truncated": return "Whether Pocket capped the raw bytes it inspected.";
            case "raw_hex": case "hex": case "data_hex": return "Bytes represented in hexadecimal. Available when retained by the collector.";
            case "ad_fields": return "Bluetooth advertisement data elements, each with its type and byte count.";
            case "type": case "bytes": return "For an advertisement element these give its numeric data type or payload length in bytes.";
            case "flags": return "Bluetooth advertising flags bitmask, if supplied.";
            case "malformed_ad": return "An advertising element declared more bytes than remained available.";
            case "companies": case "company": return "Bluetooth SIG company clue from a manufacturer data identifier. One company can supply many products.";
            case "id": return "Identifier in the enclosing record. In a Bluetooth companies entry it is the numeric SIG company identifier.";
            case "services": case "uuid": case "signature": return "Service identifier or public service-family clue found in the advertisement.";
            case "format": return "Format inferred by matching documented advertisement bytes.";
            case "solicited_services": return "Services the advertising device is requesting.";
            case "legacy": return "Whether Android marked this as a legacy BLE advertisement.";
            case "primary_phy": case "secondary_phy": return "Android Bluetooth physical-layer code for the advertising channel.";
            case "advertising_sid": case "sid_advertising": return "Bluetooth advertising set identifier when supplied.";
            case "data_status": return "Android's completeness status for advertising data.";
            case "periodic_interval_1_25ms": return "Periodic advertising interval in units of 1.25 milliseconds.";
            case "observer_gps": case "fix": return "Location of the receiving instrument paired with this measurement.";
            case "lat": case "lon": return "Latitude or longitude in decimal degrees. In a receiver fix this locates the phone.";
            case "accuracy_m": return "Estimated horizontal uncertainty of the receiver fix, in metres.";
            case "source": case "from": return "Originating node in a mesh packet, when supplied.";
            case "packet_id": return "Packet identifier supplied by the mesh radio.";
            case "path": case "relay": case "relay_node": return "Reported or inferred mesh relay evidence. Intermediate nodes may be unknown.";
            case "hop_start": case "hop_limit": return "Initial or remaining mesh hop budget when supplied.";
            case "via_mqtt": case "mqtt": return "Whether the mesh report is flagged as traveling via MQTT.";
            case "site": return "Site label supplied in this collection context.";
            default: return "Source-specific field. Pocket preserves the supplied value. Its interpretation is undocumented in this version.";
        }
    }

    static void flatten(Object value, String path, List<String[]> fields) {
        if (value instanceof JSONObject) {
            JSONObject object=(JSONObject)value;
            List<String> keys=new ArrayList<>();
            object.keys().forEachRemaining(keys::add);
            Collections.sort(keys);
            for (String key:keys) {
                Object item=object.opt(key);
                String full=path.isEmpty()?key:path+"."+key;
                String label=item instanceof JSONArray ? ((JSONArray)item).length()+" entries" :
                        item instanceof JSONObject ? "field group" : JSONObject.NULL.equals(item) ? "null · no value supplied" : String.valueOf(item);
                String description="metadata.sid".equals(full) ? "Bluetooth advertising set identifier reported by Android. A different field identifies the Pocket survey." : meaning(key);
                fields.add(new String[]{full,label,description});
                flatten(item,full,fields);
            }
        } else if (value instanceof JSONArray) {
            JSONArray array=(JSONArray)value;
            for (int n=0;n<array.length();n++) {
                Object item=array.opt(n);
                String full=path+"["+n+"]";
                if (item instanceof JSONObject || item instanceof JSONArray) flatten(item,full,fields);
                else fields.add(new String[]{full,String.valueOf(item),"Entry in the enclosing list."});
            }
        }
    }

    static void show(Activity a,JSONObject row) { show(a,row,()->{}); }
    static void show(Activity a,JSONObject row,Runnable done) {
        List<String[]> fields=new ArrayList<>();
        flatten(row,"",fields);
        LinearLayout body=RegistryForms.form(a);
        if (RadioLabel.applies(row)) RegistryForms.text(body,RadioLabel.details(row));
        if (WifiRoles.accessPoint(row)) {
            RegistryForms.text(body,WifiRoles.discoveryDetails(row));
            android.widget.Button clients=new android.widget.Button(a);
            clients.setText("Who was connected? · AP reports");clients.setAllCaps(false);
            clients.setOnClickListener(v->NetworkReviewActivity.forRadio(a,row));body.addView(clients);
        }
        if (SignalTrend.fresh(row) && row.has("key") && row.has("session")
                && row.optBoolean("saved_frame",true)) {
            android.widget.Button history=new android.widget.Button(a);
            history.setText("Signal trend and range");history.setAllCaps(false);
            history.setOnClickListener(v->SignalReviewActivity.open(a,row));body.addView(history);
        }
        String elements=BroadcastFields.describe(row);
        if (!elements.isEmpty()) {
            Button other=new Button(a);
            other.setText("Other broadcast fields"); other.setAllCaps(false);
            other.setOnClickListener(v->{
                LinearLayout content=RegistryForms.form(a);
                TextView dump=RegistryForms.text(content, elements);
                dump.setTextIsSelectable(true);
                dump.setTypeface(Typeface.MONOSPACE);
                ScrollView scroll=RegistryForms.scroll(a,content);
                new AlertDialog.Builder(a).setTitle("Other broadcast fields").setView(scroll)
                        .setPositiveButton("Back",null).show();
            });
            body.addView(other);
        }
        EditText search=new EditText(a);
        search.setSingleLine(true); search.setHint("Find a field or meaning");
        body.addView(search);
        TextView details=RegistryForms.text(body,"");
        details.setTextIsSelectable(true);
        Runnable render=()->{
            String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            StringBuilder out=new StringBuilder();
            for (String[] f:fields) {
                if (!query.isEmpty() && !(f[0]+" "+f[2]).toLowerCase(Locale.ROOT).contains(query)) continue;
                String v=f[1].length()>150?f[1].substring(0,147)+"…":f[1];
                out.append(f[0]).append(" = ").append(v).append('\n').append(f[2]).append("\n\n");
            }
            details.setText(out.length()==0?"No matching fields":out.toString().trim());
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int n,int after){}
            public void onTextChanged(CharSequence s,int st,int before,int count){render.run();}
            public void afterTextChanged(android.text.Editable s){}
        });
        render.run(); body.setFocusableInTouchMode(true); body.requestFocus();
        new AlertDialog.Builder(a).setTitle("Reading field guide").setView(RegistryForms.scroll(a,body))
                .setNeutralButton("Original JSON",(d,w)->original(a,row,done))
                .setPositiveButton("Done",(dialog,which)->done.run()).setOnCancelListener(dialog->done.run()).show();
    }

    static void original(Activity a, JSONObject row, Runnable done) {
        TextView raw=new TextView(a); raw.setTypeface(Typeface.MONOSPACE); raw.setTextIsSelectable(true);
        try {raw.setText(row.toString(2));}catch(JSONException invalid){raw.setText(row.toString());}
        ScrollView scroll=new ScrollView(a); scroll.addView(raw);
        new AlertDialog.Builder(a).setTitle("Original JSON").setView(scroll).setPositiveButton("Done",(dialog,which)->done.run()).setOnCancelListener(dialog->done.run()).show();
    }
}
