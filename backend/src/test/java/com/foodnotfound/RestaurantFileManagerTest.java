package com.foodnotfound;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.model.CatalogRestaurant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Phase 4 tests for the restaurants.v2 reader (fictional fixtures only). */
class RestaurantFileManagerTest {

    private CatalogRestaurant[] load(Path dir, RestaurantFileManager.LoadStats stats) {
        return new RestaurantFileManager().load(dir.toString(), stats);
    }

    @Test
    void validFixtureLoads(@TempDir Path dir) throws IOException {
        Fixture.restaurantsFile(dir, Fixture.ROW_TEMPLATE);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length);
        assertEquals(0, stats.skippedRows);
        assertEquals(1, stats.rowsLoaded);
        assertEquals("R00001", rows[0].getRestaurantId());
    }

    @Test
    void wrongSchemaLineRejected(@TempDir Path dir) throws IOException {
        Fixture.write(dir.resolve("restaurants.txt"),
                "#schema=restaurants.v1|source=old", Fixture.HEADER, Fixture.ROW_TEMPLATE);
        assertThrows(DatasetException.class, () -> load(dir, new RestaurantFileManager.LoadStats()));
    }

    @Test
    void wrongColumnCountCounted(@TempDir Path dir) throws IOException {
        // A row with only 36 fields: skipped and counted, not loaded.
        String shortRow = Fixture.ROW_TEMPLATE.substring(0, Fixture.ROW_TEMPLATE.length() - 2);
        Fixture.restaurantsFile(dir, shortRow, Fixture.ROW_TEMPLATE);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length, "the good row still loads");
        assertEquals(1, stats.skippedRows, "the short row is counted");
        assertTrue(stats.skipReasons[0].contains("fields"), "reason names the field count");
    }

    @Test
    void badLatSkipped(@TempDir Path dir) throws IOException {
        // Replace the lat field (field 8) with junk.
        String[] f = Fixture.ROW_TEMPLATE.split("\\|", -1);
        f[7] = "not-a-number";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < f.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(f[i]);
        }
        Fixture.restaurantsFile(dir, sb.toString());
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(0, rows.length);
        assertEquals(1, stats.skippedRows);
        assertTrue(stats.skipReasons[0].contains("numeric"));
    }

    @Test
    void missingFileFallsBackToBak(@TempDir Path dir) throws IOException {
        Fixture.bakFile(dir, Fixture.ROW_TEMPLATE);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length, "the .bak copy is used when the main file is missing");
    }

    @Test
    void bothMissingThrowsClearException(@TempDir Path dir) {
        DatasetException e = assertThrows(DatasetException.class,
                () -> load(dir, new RestaurantFileManager.LoadStats()));
        assertTrue(e.getMessage().contains("restaurants.txt"));
    }

    @Test
    void preservationOfAll37Fields(@TempDir Path dir) throws IOException {
        // A row with every field distinctive, an escaped pipe in the name and
        // an escaped newline in the address, plus empty dish/meal evidence.
        String escapedName = "Restoran A\\pB";      // \p decodes to |
        String escapedAddr = "Line1\\nLine2";       // \n decodes to a newline
        // Fully evidence-aligned row: mealTypes empty too, so empty evidence
        // stays empty (UNKNOWN) without triggering the misalignment padding.
        String row = "R00002|way|2002|" + escapedName + "|Alt|CAFE|Brand X"
                + "|3.1234567|101.7654321|WAY_CENTRE|" + escapedAddr + "|Z99"
                + "|C06;S_CAFE|C06|Coffee;Bubble tea|coffee_shop;bubble_tea"
                // 17 mealTypes (empty), 18 dishTypes (empty), 19 factualTags
                + "|||HALAL_TAGGED_OSM"
                // 20-26: priceKnown, min, max, basis, bandIds, source, checked
                + "|false||||PX||"
                // 27-32: hours, website, status, verification, collected, sourceUpd
                + "|24/7|https://x.example|ACTIVE|AUTO|2026-11-30|"
                // 33-37: evidence columns + hints
                + "|OSM_TAG_SUPPORTED;OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED;OSM_TAG_SUPPORTED"
                + "|||N01:sushi";
        Fixture.restaurantsFile(dir, row);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length);
        CatalogRestaurant r = rows[0];
        assertEquals("R00002", r.getRestaurantId());
        assertEquals("way", r.getOsmType());
        assertEquals(2002, r.getOsmId());
        assertEquals("Restoran A|B", r.getName(), "the escaped pipe decodes");
        assertEquals("Alt", r.getAltNames());
        assertEquals("CAFE", r.getEstablishmentType());
        assertEquals("Brand X", r.getBrand());
        assertEquals(3.1234567, r.getLat(), 1e-12);
        assertEquals(101.7654321, r.getLon(), 1e-12);
        assertEquals("WAY_CENTRE", r.getCoordBasis());
        assertEquals("Line1\nLine2", r.getAddress(), "the escaped newline decodes");
        assertEquals("Z99", r.getZoneId());
        assertEquals("C06", r.getPrimaryCategoryId());
        assertEquals(2, r.getCategoryIds().length);
        assertEquals("S_CAFE", r.getCategoryIds()[1]);
        assertEquals(2, r.getCuisines().length);
        assertEquals("Coffee", r.getCuisines()[0]);
        assertEquals("coffee_shop;bubble_tea", r.getRawCuisine());
        assertEquals(0, r.getMealTypes().length, "mealTypes empty in this aligned fixture");
        assertEquals(1, r.getFactualTags().length);
        assertEquals("HALAL_TAGGED_OSM", r.getFactualTags()[0]);
        assertEquals(false, r.isPriceKnown());
        assertEquals("PX", r.getPriceBandIds()[0]);
        assertEquals("24/7", r.getOpeningHoursRaw());
        assertEquals("https://x.example", r.getWebsite());
        assertEquals("ACTIVE", r.getStatus());
        assertEquals("AUTO", r.getVerificationStatus());
        assertEquals("2026-11-30", r.getCollectedAt());
        assertEquals("", r.getSourceUpdatedAt());
        assertEquals(2, r.getCategoryEvidence().length);
        assertEquals(2, r.getCuisineEvidence().length);
        // Empty dish/meal evidence stays EMPTY (= UNKNOWN), never defaulted.
        assertEquals(0, r.getDishTypeEvidence().length);
        assertEquals(0, r.getMealTypeEvidence().length);
        assertEquals(1, r.getNameHints().length);
        assertEquals("N01:sushi", r.getNameHints()[0]);
    }

    @Test
    void roundTripWriteIsIdentical(@TempDir Path dir) throws IOException {
        // Read, then write with the same writer logic: identical fields.
        String distinctive = "R00003|node|3003|Round Trip Café|Alt|RESTAURANT|Brand"
                + "|3.1111111|101.6666666|NODE|Address A|Z99"
                + "|C01|C01|Malaysian|malaysian|MAIN"
                // 18 dish, 19 factual empty; 20-26 price block
                + "|NOODLES||false||||PX||"
                // 27-32 hours/website/status/verification/collected/sourceUpd
                + "|Mo-Fr 08:00-17:00|https://rt.example|ACTIVE|AUTO|2026-11-30|"
                // 33-37 evidence + hints
                + "|OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED|||";
        // (MealTypes=MAIN above; dish=NOODLES; factualTags empty.)
        Fixture.restaurantsFile(dir, distinctive);
        RestaurantFileManager fm = new RestaurantFileManager();
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] first = fm.load(dir.toString(), stats);
        // Write back to a second dir and load again.
        Path dir2 = Files.createTempDirectory("rt");
        fm.write(dir2.toString(), first, first.length);
        RestaurantFileManager.LoadStats stats2 = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] second = fm.load(dir2.toString(), stats2);
        assertEquals(1, second.length);
        CatalogRestaurant a = first[0];
        CatalogRestaurant b = second[0];
        assertEquals(a.getRestaurantId(), b.getRestaurantId());
        assertEquals(a.getName(), b.getName(), "escaped characters survive the round trip");
        assertEquals(a.getAddress(), b.getAddress());
        assertEquals(a.getLat(), b.getLat(), 1e-12);
        assertEquals(a.getCategoryIds().length, b.getCategoryIds().length);
        assertEquals(a.getCuisineEvidence().length, b.getCuisineEvidence().length);
        assertEquals(a.getDishTypeEvidence().length, b.getDishTypeEvidence().length,
                "empty evidence stays empty after the round trip");
        assertNotNull(b.getStatus());
    }

    @Test
    void evidenceShortRowLoadsAndCountsAsMisaligned(@TempDir Path dir) throws IOException {
        // cuisine has 2 values but cuisineEvidence only 1 (NON-EMPTY but short):
        // real corruption -> evidenceMisalignedRows, loaded, missing = UNKNOWN.
        String m = "R00004|node|4004|Misaligned||RESTAURANT||3.1000000|101.6000000|NODE||Z99"
                // 13 categoryIds (2), 14 primary, 15 cuisines (2), 16 raw, 17 meal
                + "|C05;S_LIGHT|C05|Japanese;Korean|raw|MAIN"
                // 18 dish, 19 factual; 20-26 price block
                + "|||false||||PX||"
                // 27-32
                + "|24/7|https://t.example|ACTIVE|AUTO|2026-11-30|"
                // 33-37: ONE category evidence, ONE cuisine evidence (short!).
                + "|OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED|||";
        // categoryIds has 2, categoryEvidence 1 -> misaligned path.
        Fixture.restaurantsFile(dir, m);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length, "the row still loads");
        assertEquals(1, stats.evidenceMisalignedRows, "real corruption is misaligned");
        // The same row also has mealTypes with empty meal evidence: the
        // expected-ungraded state, so the ungraded meal counter fires too.
        assertEquals(1, stats.ungradedMealRows, "meal value without evidence = ungraded");
        assertEquals(0, stats.ungradedDishRows);
        // The padded evidence entry is "" = UNKNOWN for the second category.
        assertEquals(2, rows[0].getCategoryIds().length);
        assertEquals(2, rows[0].getCategoryEvidence().length);
        assertEquals("UNKNOWN", CatalogRestaurant.evidenceAt(
                rows[0].getCategoryIds(), rows[0].getCategoryEvidence(), 1));
    }

    @Test
    void valuesWithEntirelyEmptyEvidenceCountAsUngraded(@TempDir Path dir) throws IOException {
        // mealTypes/dishTypes non-empty, their evidence columns entirely empty:
        // the expected R3 state -> ungraded counters, NOT misaligned.
        // (categoryIds/cuisines carry aligned evidence so only meal/dish fire.)
        String m = "R00005|node|5005|Ungraded||RESTAURANT||3.1000000|101.6000000|NODE||Z99"
                + "|C01|C01|Malaysian|malaysian|MAIN"
                // 18 dishTypes=NOODLES (value), 19 factualTags
                + "|NOODLES||false||||PX||"
                // 27-32
                + "|24/7|https://t.example|ACTIVE|AUTO|2026-11-30|"
                // 33-37: category/cuisine evidence aligned; dish/meal EMPTY.
                + "|OSM_TAG_SUPPORTED|OSM_TAG_SUPPORTED|||";
        Fixture.restaurantsFile(dir, m);
        RestaurantFileManager.LoadStats stats = new RestaurantFileManager.LoadStats();
        CatalogRestaurant[] rows = load(dir, stats);
        assertEquals(1, rows.length);
        assertEquals(0, stats.evidenceMisalignedRows, "expected R3 state is not corruption");
        assertEquals(1, stats.ungradedDishRows, "dishTypes present, dish evidence empty");
        assertEquals(1, stats.ungradedMealRows, "mealTypes present, meal evidence empty");
        assertEquals(0, stats.ungradedCategoryRows);
        assertEquals(0, stats.ungradedCuisineRows);
        assertEquals(2, stats.ungradedEvidenceRows, "two affected columns on this row");
        // The padded entry is UNKNOWN, so the value is never a filter match.
        assertEquals("UNKNOWN", CatalogRestaurant.evidenceAt(
                rows[0].getDishTypes(), rows[0].getDishTypeEvidence(), 0));
    }
}
