package com.digitaldropkick.radio;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Locale;

/** Public station profile, installed through the local file picker. No bearer credentials. */
public final class StationEndpoint {
    public static final int MAX = 64 * 1024 * 1024;
    public final String address, name, installation, fingerprint;
    public final X509Certificate certificate;

    public static boolean allowed(String value, boolean debug) {
        if (debug && "10.0.2.2".equals(value)) return true;
        String[] f = value.split("[.]", -1);
        if (f.length != 4 || !"100".equals(f[0])) return false;
        for (int i = 1; i < 4; i++)
            if (!f[i].matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(f[i]) > 255) return false;
        return Integer.parseInt(f[1]) >= 64 && Integer.parseInt(f[1]) <= 127;
    }

    public static String sha(byte[] b) throws Exception {
        StringBuilder h = new StringBuilder();
        for (byte v : MessageDigest.getInstance("SHA-256").digest(b))
            h.append(String.format(Locale.US, "%02x", v & 255));
        return h.toString();
    }

    public StationEndpoint(String profile, boolean debug) throws Exception {
        if (profile.length() > 12288) throw new IllegalArgumentException();
        JSONObject j = new JSONObject(profile);
        name = j.getString("name");
        address = j.getString("address");
        installation = j.getString("installation");
        if (j.length() != 5
                || j.getInt("v") != 1
                || !name.matches("[a-z][a-z0-9_-]{0,31}")
                || !allowed(address, debug)
                || !installation.matches("[a-zA-Z0-9._-]{1,80}"))
            throw new IllegalArgumentException();
        byte[] der = Base64.getDecoder().decode(j.getString("certificate"));
        certificate =
                (X509Certificate)
                        CertificateFactory.getInstance("X.509")
                                .generateCertificate(new ByteArrayInputStream(der));
        certificate.checkValidity();
        if (!MessageDigest.isEqual(der, certificate.getEncoded())
                || certificate.getBasicConstraints() >= 0) throw new IllegalArgumentException();
        boolean matches = false;
        for (java.util.List<?> entry : certificate.getSubjectAlternativeNames())
            if (Integer.valueOf(7).equals(entry.get(0)) && address.equals(entry.get(1)))
                matches = true;
        if (!matches) throw new IllegalArgumentException();
        fingerprint = sha(der);
    }

    public String binding() throws Exception {
        return sha(
                (name + "|" + address + "|" + installation + "|" + fingerprint)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
