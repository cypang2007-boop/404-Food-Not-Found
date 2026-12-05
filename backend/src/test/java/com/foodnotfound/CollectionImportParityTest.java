package com.foodnotfound;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import com.foodnotfound.io.EnrichmentFileManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Real-loader parity for Python-generated fictional collection fixtures. */
class CollectionImportParityTest {
    @TempDir Path temp;

    /**
     * Precondition: COLLECTION_PYTHON (or python on PATH) has Pillow installed.
     * Postcondition: temporary importer output loads without rejections or orphans.
     */
    @Test
    void syntheticImporterOutputLoadsWithNoRejectedRows() throws Exception {
        Path repo = Path.of("..").toAbsolutePath().normalize();
        String python = System.getenv("COLLECTION_PYTHON");
        if (python == null || python.isBlank()) python = "python";
        Path log = temp.resolve("fixture.log");
        Process process = new ProcessBuilder(python,
                repo.resolve("tools/collection/fixtures/create_fixture.py").toString(),
                temp.toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean finished = process.waitFor(45, TimeUnit.SECONDS);
        if (!finished) process.destroyForcibly();
        assertTrue(finished, "Synthetic fixture generation timed out");
        assertEquals(0, process.exitValue(), () -> {
            try { return Files.readString(log); }
            catch (Exception error) { return error.toString(); }
        });
        String[] ids = {"T91001", "T91002", "T91003", "T91004", "T91005", "T91006"};
        EnrichmentFileManager.EnrichmentData data = new EnrichmentFileManager().loadAll(
                temp.resolve("imported").toString(), temp.resolve("media").toString(), ids, ids.length);
        assertEquals(8, data.itemCount);
        assertEquals(5, data.profileCount);
        assertEquals(3, data.menuAssetCount);
        assertEquals(1, data.photoCount);
        assertEquals(0, data.rangeCount);
        assertEquals(0, data.stats.totalOrphans);
        assertEquals(0, data.stats.priceConflicts);
        assertEquals(0, data.stats.priceItemsRejected);
        assertEquals(0, data.stats.priceProfilesRejected);
        assertEquals(0, data.stats.menuAssetsRejected);
        assertEquals(0, data.stats.storefrontPhotosRejected);
        assertEquals(0, data.stats.menuRangesRejected);
        for (int rejected : data.stats.rejectedFieldCount) assertEquals(0, rejected);
        for (boolean invalid : data.stats.invalidHeader) assertFalse(invalid);
        int sides = 0, sets = 0, branches = 0;
        for (int i = 0; i < data.itemCount; i++) {
            assertNotEquals("T91006", data.items[i].getRestaurantId());
            assertEquals("Synthetic dish | ; \\ example", data.items[i].getDishName());
            if ("SIDE".equals(data.items[i].getMealType())) {
                sides++;
                assertFalse(data.items[i].isEligibleForBands());
            }
            if ("4".equals(data.items[i].getServesPeople())) {
                sets++;
                assertEquals("SHARING", data.items[i].getPortionClass());
                assertFalse(data.items[i].isEligibleForBands());
            }
            if ("T91004".equals(data.items[i].getRestaurantId())
                    || "T91005".equals(data.items[i].getRestaurantId())) {
                branches++;
                assertEquals("T91003-MENU-01", data.items[i].getMenuAssetId());
            }
        }
        assertEquals(1, sides);
        assertEquals(1, sets);
        assertEquals(2, branches);
    }
}
