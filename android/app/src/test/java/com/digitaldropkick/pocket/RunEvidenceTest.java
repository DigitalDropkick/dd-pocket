package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;

public class RunEvidenceTest {
    private static InputStream nested(String name, boolean damaged, boolean include)
            throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        StringBuilder sums = new StringBuilder();
        try (ZipOutputStream z = new ZipOutputStream(data)) {
            for (String member : new String[] {"session.json", name}) {
                byte[] payload =
                        member.equals("session.json")
                                ? "{\"id\":\"fixture\"}".getBytes(StandardCharsets.UTF_8)
                                : new byte[] {-1, 0, 1};
                sums.append(SurveyExports.digest(new ByteArrayInputStream(payload)))
                        .append("  ")
                        .append(member)
                        .append("\n");
                z.putNextEntry(new ZipEntry(member));
                z.write(payload);
                if (damaged && member.equals(name)) z.write(9);
                z.closeEntry();
            }
            if (include) {
                z.putNextEntry(new ZipEntry("SHA256SUMS"));
                z.write(sums.toString().getBytes(StandardCharsets.US_ASCII));
                z.closeEntry();
            }
        }
        return new ByteArrayInputStream(data.toByteArray());
    }

    @Test
    public void checkIdentityAndInnerChecksumsBeforeSharing() throws Exception {
        String pcap = "2412.beacons.pcap";
        RunEvidence.verifyNative(nested(pcap, false, true), "fixture");
        assertThrows(
                IOException.class,
                () -> RunEvidence.verifyNative(nested(pcap, false, true), "other"));
        assertThrows(
                IOException.class,
                () -> RunEvidence.verifyNative(nested(pcap, true, true), "fixture"));
        assertThrows(
                IOException.class,
                () -> RunEvidence.verifyNative(nested(pcap, false, false), "fixture"));
        assertThrows(
                IOException.class,
                () -> RunEvidence.verifyNative(nested("../" + pcap, false, true), "fixture"));
    }
}
