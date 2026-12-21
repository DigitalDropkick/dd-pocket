package com.digitaldropkick.pocket;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.*;
import android.os.*;
import android.widget.CheckBox;

import org.json.*;

/** Optional public GNSS receiver output. This never runs on a temporary or location-off session. */
final class GnssEvidence {
    static final String KEY = "gps_originals";
    static final String LABEL = "Save GPS source data · applies to future GPS runs in both apps";
    static final String NOTICE =
            "Adds private NMEA sentences and satellite measurements when available. Extra storage"
                    + " and power. No additional fixes counted.";
    private final LocationManager manager;
    private final Handler handler;
    private final Sink sink;
    private boolean enabled;

    interface Sink {
        void event(String kind, long received, JSONObject value);
    }

    static boolean selected(Context c) {
        return c.getSharedPreferences("sweep-options", 0).getBoolean(KEY, false);
    }

    static CheckBox setting(Context c) {
        CheckBox box = new CheckBox(c);
        box.setText(LABEL);
        box.setChecked(selected(c));
        box.setOnCheckedChangeListener(
                (v, checked) ->
                        c.getSharedPreferences("sweep-options", 0)
                                .edit()
                                .putBoolean(KEY, checked)
                                .apply());
        return box;
    }

    GnssEvidence(LocationManager manager, Handler handler, Sink sink) {
        this.manager = manager;
        this.handler = handler;
        this.sink = sink;
    }

    static JSONObject nmea(String sentence, long timestamp) throws JSONException {
        return new JSONObject()
                .put("version", "nmea/1")
                .put("provider_time_ms", timestamp)
                .put("sentence", sentence);
    }

    static JSONObject fix(Location l) throws JSONException {
        JSONObject f =
                new JSONObject()
                        .put("time_ms", l.getTime())
                        .put("elapsed_ns", l.getElapsedRealtimeNanos());
        if (l.hasElapsedRealtimeUncertaintyNanos())
            f.put("elapsed_uncertainty_ns", l.getElapsedRealtimeUncertaintyNanos());
        if (l.hasAltitude()) f.put("altitude_m", l.getAltitude());
        if (l.hasVerticalAccuracy()) f.put("vertical_accuracy_m", l.getVerticalAccuracyMeters());
        if (l.hasSpeed()) f.put("speed_m_s", l.getSpeed());
        if (l.hasSpeedAccuracy()) f.put("speed_accuracy_m_s", l.getSpeedAccuracyMetersPerSecond());
        if (l.hasBearing()) f.put("receiver_course_deg", l.getBearing());
        if (l.hasBearingAccuracy()) f.put("course_accuracy_deg", l.getBearingAccuracyDegrees());
        if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude())
            f.put("msl_altitude_m", l.getMslAltitudeMeters());
        if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitudeAccuracy())
            f.put("msl_accuracy_m", l.getMslAltitudeAccuracyMeters());
        return f;
    }

    // Preserve optional numeric values including signed zero and nonfinite receiver sentinels.
    private static String number(double v) {
        return Double.toString(v);
    }

    private static JSONObject clock(GnssClock c) throws JSONException {
        JSONObject x =
                new JSONObject()
                        .put("time_ns", c.getTimeNanos())
                        .put("discontinuities", c.getHardwareClockDiscontinuityCount());
        if (c.hasLeapSecond()) x.put("leap_s", c.getLeapSecond());
        if (c.hasTimeUncertaintyNanos())
            x.put("time_uncertainty_ns", number(c.getTimeUncertaintyNanos()));
        if (c.hasFullBiasNanos()) x.put("full_bias_ns", c.getFullBiasNanos());
        if (c.hasBiasNanos()) x.put("bias_ns", number(c.getBiasNanos()));
        if (c.hasBiasUncertaintyNanos())
            x.put("bias_uncertainty_ns", number(c.getBiasUncertaintyNanos()));
        if (c.hasDriftNanosPerSecond()) x.put("drift_ns_s", number(c.getDriftNanosPerSecond()));
        if (c.hasDriftUncertaintyNanosPerSecond())
            x.put("drift_uncertainty_ns_s", number(c.getDriftUncertaintyNanosPerSecond()));
        if (c.hasElapsedRealtimeNanos()) x.put("elapsed_ns", c.getElapsedRealtimeNanos());
        if (c.hasElapsedRealtimeUncertaintyNanos())
            x.put("elapsed_uncertainty_ns", number(c.getElapsedRealtimeUncertaintyNanos()));
        if (c.hasReferenceConstellationTypeForIsb())
            x.put("isb_constellation", c.getReferenceConstellationTypeForIsb());
        if (c.hasReferenceCarrierFrequencyHzForIsb())
            x.put("isb_frequency_hz", number(c.getReferenceCarrierFrequencyHzForIsb()));
        if (c.hasReferenceCodeTypeForIsb()) x.put("isb_code", c.getReferenceCodeTypeForIsb());
        return x;
    }

    @SuppressWarnings("deprecation")
    private static JSONObject measurement(GnssMeasurement m) throws JSONException {
        JSONObject x =
                new JSONObject()
                        .put("sv", m.getSvid())
                        .put("constellation", m.getConstellationType())
                        .put("state", m.getState())
                        .put("time_offset_ns", number(m.getTimeOffsetNanos()))
                        .put("received_sv_time_ns", m.getReceivedSvTimeNanos())
                        .put("received_sv_uncertainty_ns", m.getReceivedSvTimeUncertaintyNanos())
                        .put("cn0_db_hz", number(m.getCn0DbHz()))
                        .put("pseudorange_rate_m_s", number(m.getPseudorangeRateMetersPerSecond()))
                        .put(
                                "pseudorange_rate_uncertainty_m_s",
                                number(m.getPseudorangeRateUncertaintyMetersPerSecond()))
                        .put("adr_state", m.getAccumulatedDeltaRangeState())
                        .put("adr_m", number(m.getAccumulatedDeltaRangeMeters()))
                        .put(
                                "adr_uncertainty_m",
                                number(m.getAccumulatedDeltaRangeUncertaintyMeters()))
                        .put("multipath", m.getMultipathIndicator());
        if (m.hasBasebandCn0DbHz()) x.put("baseband_cn0_db_hz", number(m.getBasebandCn0DbHz()));
        if (m.hasCarrierFrequencyHz()) x.put("carrier_hz", number(m.getCarrierFrequencyHz()));
        if (m.hasCarrierCycles()) x.put("cycles", m.getCarrierCycles());
        if (m.hasCarrierPhase()) x.put("phase", number(m.getCarrierPhase()));
        if (m.hasCarrierPhaseUncertainty())
            x.put("phase_uncertainty", number(m.getCarrierPhaseUncertainty()));
        if (m.hasSnrInDb()) x.put("snr_db", number(m.getSnrInDb()));
        if (m.hasAutomaticGainControlLevelDb())
            x.put("agc_db", number(m.getAutomaticGainControlLevelDb()));
        if (m.hasCodeType()) x.put("code_type", m.getCodeType());
        if (m.hasFullInterSignalBiasNanos())
            x.put("full_isb_ns", number(m.getFullInterSignalBiasNanos()));
        if (m.hasFullInterSignalBiasUncertaintyNanos())
            x.put("full_isb_uncertainty_ns", number(m.getFullInterSignalBiasUncertaintyNanos()));
        if (m.hasSatelliteInterSignalBiasNanos())
            x.put("sv_isb_ns", number(m.getSatelliteInterSignalBiasNanos()));
        if (m.hasSatelliteInterSignalBiasUncertaintyNanos())
            x.put("sv_isb_uncertainty_ns", number(m.getSatelliteInterSignalBiasUncertaintyNanos()));
        return x;
    }

    static JSONObject batch(GnssMeasurementsEvent e) throws JSONException {
        JSONArray measurements = new JSONArray();
        JSONObject row =
                new JSONObject()
                        .put("version", "android-gnss/1")
                        .put("clock", clock(e.getClock()))
                        .put("measurements", measurements);
        for (GnssMeasurement m : e.getMeasurements()) {
            try {
                measurements.put(measurement(m));
            } catch (RuntimeException missing) {
                measurements.put(JSONObject.NULL);
                row.put("incomplete", true);
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            JSONArray levels = new JSONArray();
            row.put("agc", levels);
            for (GnssAutomaticGainControl level : e.getGnssAutomaticGainControls())
                levels.put(
                        new JSONObject()
                                .put("level_db", number(level.getLevelDb()))
                                .put("constellation", level.getConstellationType())
                                .put("carrier_hz", level.getCarrierFrequencyHz()));
            if (Build.VERSION.SDK_INT >= 34 && e.hasIsFullTracking())
                row.put("full_tracking", e.isFullTracking());
        }
        return row;
    }

    private final OnNmeaMessageListener sentences = this::sentence;

    private void sentence(String sentence, long timestamp) {
        if (!enabled) return;
        long arrived = System.currentTimeMillis();
        try {
            sink.event("nmea", arrived, nmea(sentence, timestamp));
        } catch (JSONException | RuntimeException problem) {
            sink.event("nmea", arrived, null);
        }
    }

    private final GnssMeasurementsEvent.Callback callbacks =
            new GnssMeasurementsEvent.Callback() {
                @Override
                public void onGnssMeasurementsReceived(GnssMeasurementsEvent e) {
                    if (!enabled) return;
                    long arrived = System.currentTimeMillis();
                    try {
                        sink.event("gnss", arrived, batch(e));
                    } catch (JSONException | RuntimeException problem) {
                        sink.event("gnss", arrived, null);
                    }
                }
            };

    @SuppressLint("MissingPermission")
    JSONObject start() throws JSONException {
        enabled = true;
        boolean nm = false, raw = false;
        try {
            nm = manager.addNmeaListener(sentences, handler);
        } catch (RuntimeException ignored) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 33)
                raw =
                        manager.registerGnssMeasurementsCallback(
                                new GnssMeasurementRequest.Builder()
                                        .setIntervalMillis(3000)
                                        .setFullTracking(false)
                                        .build(),
                                handler::post,
                                callbacks);
        } catch (RuntimeException ignored) {
        }
        return new JSONObject()
                .put("nmea_registered", nm)
                .put("measurements_registered", raw)
                .put("requested_interval_ms", raw ? 3000 : null);
    }

    void stop() {
        enabled = false;
        try {
            manager.removeNmeaListener(sentences);
        } catch (RuntimeException ignored) {
        }
        try {
            manager.unregisterGnssMeasurementsCallback(callbacks);
        } catch (RuntimeException ignored) {
        }
    }
}
