package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.zip.ZipFile;

public class SavedResultsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void partialBeaconMeasurementsAndFailedRestorationAreIndependent() throws Exception {
        JSONObject coverage =
                new JSONObject()
                        .put("frequency_mhz", 2412)
                        .put("status", "observed")
                        .put("valid_beacons", 7);
        JSONObject report =
                new JSONObject()
                        .put("schema", ReportModel.ROOT_SURVEY)
                        .put("session", new JSONObject().put("state", "recovery_unverified"))
                        .put(
                                "inventory",
                                new JSONObject()
                                        .put("coverage", new JSONArray().put(coverage))
                                        .put("observations", new JSONArray()))
                        .put(
                                "recovery",
                                new JSONObject()
                                        .put("outcome", "unverified")
                                        .put("association", "unverified"));
        ReportModel model = ReportModel.from(report);
        assertTrue(model.note.contains("7 valid beacons"));
        assertTrue(
                model.rows.stream()
                        .anyMatch(
                                row ->
                                        row.category.equals(ReportModel.LIMIT)
                                                && row.detail.contains("association")));
        assertTrue(
                model.rows.stream()
                        .anyMatch(row -> row.title.equals("2412 MHz") && row.samples == 7));
    }

    @Test
    public void selectedComparisonExportContainsExactViewAndBothDigests() throws Exception {
        Path dir = tmp.getRoot().toPath(),
                original = dir.resolve("original.zip"),
                selected = dir.resolve("comparison.json"),
                combined = dir.resolve("combined.zip");
        Files.write(original, new byte[] {1, 2, 3});
        Files.write(
                selected, "{\"comparison\":{\"survey_id\":7}}".getBytes(StandardCharsets.UTF_8));
        RetainedResults.comparisonArchive(combined, original, selected);
        try (ZipFile zip = new ZipFile(combined.toFile())) {
            assertArrayEquals(
                    Files.readAllBytes(selected),
                    zip.getInputStream(zip.getEntry("selected-comparison.json")).readAllBytes());
            String sums =
                    new String(
                            zip.getInputStream(zip.getEntry("SHA256SUMS")).readAllBytes(),
                            StandardCharsets.UTF_8);
            for (String line : sums.trim().split("\n")) {
                String[] fields = line.split("  ", 2);
                byte[] bytes = zip.getInputStream(zip.getEntry(fields[1])).readAllBytes();
                assertEquals(
                        fields[0],
                        SurveyExports.hex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            }
        }
    }
}
