package com.digitaldropkick.pocket;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;
import static org.junit.Assert.*;

public class BackendIntegrationTest {
    private InputStream fixture(String name) {
        InputStream input = getClass().getResourceAsStream("/dashboard/" + name);
        assertNotNull("Missing generated backend fixture " + name, input);
        return input;
    }

    @Test public void installedBackendMatchesOnlyThisBuildAndTheFixedCommands() throws Exception {
        String receipt;
        try (InputStream input = fixture("status.txt")) {
            receipt = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(DashboardActivity.matchesBackend(receipt));
        assertFalse(DashboardActivity.matchesBackend("dd-pocket-backend-v1 unavailable"));
        assertFalse(DashboardActivity.matchesBackend("dd-pocket-backend-v1 " + "0".repeat(64)));
        assertFalse(DashboardActivity.matchesBackend(receipt + "monreport"));
        List<String> dashboard = Arrays.stream(DashboardActivity.Tool.values())
                .map(tool -> tool.command).collect(Collectors.toList());
        try (InputStream input = fixture("commands.txt")) {
            List<String> backend = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .collect(Collectors.toList());
            assertEquals(backend, dashboard);
        }
        assertEquals("moninventory history home", DashboardActivity.Tool.HISTORY.command);
        assertTrue(DashboardActivity.Tool.PCAP.note.contains("option 13"));
    }

    @Test public void readsReportsFromActualBackendAndEarlierV1Layout() throws Exception {
        String[][] expected = {{"empty", "empty capture"}, {"filtered", "no usable frame evidence"},
                {"mixed", "Captures with insufficient observations: 1/2"}, {"observed", "Frames 1"},
                {"legacy-empty", "empty capture"}, {"legacy-observed", "Frames 1"},
                {"native-empty", "Insufficient observations"}, {"native-partial", "verified beacons: 1/2"}};
        for (String[] sample : expected) {
            try (InputStream input = fixture(sample[0] + ".json")) {
                assertTrue(sample[0], DashboardActivity.readReport(input).contains(sample[1]));
            }
        }
    }

    @Test public void checksPreviewSizeAndRejectsUnknownReportVersions() throws Exception {
        byte[] json = "{\"schema\":\"dd-pocket-ble-v2\",\"observations\":[]}".getBytes(StandardCharsets.UTF_8);
        byte[] exact = Arrays.copyOf(json, 1024 * 1024);
        Arrays.fill(exact, json.length, exact.length, (byte) ' ');
        assertTrue(DashboardActivity.readReport(new ByteArrayInputStream(exact)).contains("Insufficient"));
        byte[] oversized = Arrays.copyOf(exact, exact.length + 1);
        assertThrows(DashboardActivity.ReportTooLarge.class,
                () -> DashboardActivity.readReport(new ByteArrayInputStream(oversized)));
        String unknown = "{\"schema\":\"dd-pocket-ble-v99\",\"coverage\":[],\"observations\":[]}";
        assertThrows(IllegalArgumentException.class, () -> DashboardActivity.readReport(
                new ByteArrayInputStream(unknown.getBytes(StandardCharsets.UTF_8))));
    }
}
