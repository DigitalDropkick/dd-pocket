package com.digitaldropkick.pocket;

import org.json.*;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.*;

/** Optional offline acknowledgement from an independently operated receiving station. */
final class SyncReceipt {
    static PublicKey publicKey(String pem) throws Exception {
        String input = pem.trim();
        if (!input.startsWith("-----BEGIN PUBLIC KEY-----")
                || !input.endsWith("-----END PUBLIC KEY-----")
                || input.length() > 2048)
            throw new GeneralSecurityException("Expected a public EC verification key");
        String content = input.substring(26, input.length() - 24).replaceAll("\\s", "");
        ECPublicKey key =
                (ECPublicKey)
                        KeyFactory.getInstance("EC")
                                .generatePublic(
                                        new X509EncodedKeySpec(
                                                Base64.getDecoder().decode(content)));
        AlgorithmParameters named = AlgorithmParameters.getInstance("EC");
        named.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = named.getParameterSpec(ECParameterSpec.class);
        if (!spec.getOrder().equals(key.getParams().getOrder())
                || !spec.getGenerator().equals(key.getParams().getGenerator())
                || !spec.getCurve().equals(key.getParams().getCurve()))
            throw new GeneralSecurityException("Expected P-256 public key");
        return key;
    }

    static String fingerprint(PublicKey key) throws Exception {
        return SurveyExports.hex(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
    }

    static byte[] message(JSONObject ack) throws Exception {
        String id = ack.getString("session"),
                sha = ack.getString("sha256"),
                station = ack.getString("station");
        long at = ack.getLong("verified_at");
        if (!"dd-pocket-sync-receipt-v1".equals(ack.getString("schema"))
                || !id.matches("(?:[0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})")
                || !sha.matches("[0-9a-f]{64}")
                || !station.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
                || at <= 0
                || !(ack.get("verified_at") instanceof Number)
                || !Long.toString(at).equals(ack.get("verified_at").toString()))
            throw new GeneralSecurityException("Invalid acknowledgement");
        return ("dd-pocket-sync-receipt-v1\n" + id + "\n" + sha + "\n" + station + "\n" + at + "\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    static void verify(JSONObject ack, String id, String digest, PublicKey key, long now)
            throws Exception {
        byte[] bytes = message(ack);
        if (!id.equals(ack.getString("session"))
                || !digest.equals(ack.getString("sha256"))
                || ack.getLong("verified_at") > now + 300)
            throw new GeneralSecurityException("Receipt does not match this export");
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key);
        verifier.update(bytes);
        if (!verifier.verify(Base64.getDecoder().decode(ack.getString("signature"))))
            throw new GeneralSecurityException("Invalid destination signature");
    }
}
