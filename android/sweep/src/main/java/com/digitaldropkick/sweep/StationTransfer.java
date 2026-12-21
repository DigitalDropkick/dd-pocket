package com.digitaldropkick.sweep;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;

import com.digitaldropkick.radio.StationEndpoint;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;

import javax.net.ssl.*;

/** Narrow, same-signer handoff. Only the two read-only descriptors are accessible. */
public final class StationTransfer extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        if (!"deliver".equals(method)
                || c == null
                || !BuildConfig.POCKET.equals(getCallingPackage())
                || c.getPackageManager()
                                .checkSignatures(Binder.getCallingUid(), android.os.Process.myUid())
                        != PackageManager.SIGNATURE_MATCH) throw new SecurityException();
        Bundle reply = new Bundle();
        try (ParcelFileDescriptor run = extras.getParcelable("runFile");
                ParcelFileDescriptor sweep = extras.getParcelable("sweepFile")) {
            StationEndpoint site =
                    new StationEndpoint(extras.getString("profile", ""), BuildConfig.DEBUG);
            long token = Binder.clearCallingIdentity();
            try {
                String body =
                        deliver(
                                site,
                                run,
                                sweep,
                                extras.getString("digest", ""),
                                extras.getString("seal", ""));
                reply.putString("receipt", body);
            } finally {
                Binder.restoreCallingIdentity(token);
            }
        } catch (Declined rejected) {
            reply.putBoolean("declined", true);
        } catch (Exception unavailable) {
            reply.putString(
                    "state",
                    unavailable instanceof SSLException
                            ? "Certificate check failed"
                            : "Delivery unconfirmed");
        }
        return reply;
    }

    private static final class Declined extends IOException {}

    private static void stream(ParcelFileDescriptor file, OutputStream out) throws IOException {
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(file)) {
            byte[] buffer = new byte[32768];
            int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
        }
    }

    private static String deliver(
            StationEndpoint site,
            ParcelFileDescriptor run,
            ParcelFileDescriptor archive,
            String digest,
            String seal)
            throws Exception {
        long first = run.getStatSize(), second = archive.getStatSize();
        if (first < 1
                || second < 1
                || first > StationEndpoint.MAX
                || second > StationEndpoint.MAX
                || !digest.matches("[0-9a-f]{64}")
                || !seal.matches("[0-9a-f]{64}")) throw new IOException();
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setCertificateEntry("station", site.certificate);
        TrustManagerFactory factory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, factory.getTrustManagers(), null);
        URL url = new URL("https", site.address, 8744, "/pocket/v1/managed");
        HttpsURLConnection c = (HttpsURLConnection) url.openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(tls.getSocketFactory());
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(12000);
        c.setReadTimeout(90000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setFixedLengthStreamingMode(first + second);
        c.setRequestProperty("Content-Type", "application/octet-stream");
        c.setRequestProperty("X-Run-Length", String.valueOf(first));
        c.setRequestProperty("X-Run-SHA256", digest);
        c.setRequestProperty("X-Sweep-SHA256", seal);
        c.setRequestProperty("Accept-Encoding", "identity");
        try {
            c.connect();
            if (!MessageDigest.isEqual(
                    c.getServerCertificates()[0].getEncoded(), site.certificate.getEncoded()))
                throw new SSLException("Unexpected receiver certificate");
            try (OutputStream out = c.getOutputStream()) {
                stream(run, out);
                stream(archive, out);
            }
            if (c.getResponseCode() == 422) throw new Declined();
            if (c.getResponseCode() != 200
                    || !"application/json".equals(c.getContentType())
                    || c.getContentLength() < 1
                    || c.getContentLength() > 4096) throw new IOException();
            byte[] body = new byte[c.getContentLength()];
            try (DataInputStream in = new DataInputStream(c.getInputStream())) {
                in.readFully(body);
            }
            return new JSONObject(new String(body, StandardCharsets.UTF_8)).toString();
        } finally {
            c.disconnect();
        }
    }

    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        throw new UnsupportedOperationException();
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public String getType(Uri u) {
        return null;
    }
}
