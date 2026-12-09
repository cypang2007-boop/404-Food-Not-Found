package com.foodnotfound;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.MenuAsset;
import com.foodnotfound.model.MenuItem;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enrichment loader tests: orphan rejection, field-count rejection, duplicate
 * variants, price sanity, media path rules, menus.v2 range validation, and
 * the re-export safety check.
 */
class EnrichmentLoaderTest {

    @TempDir
    Path dir;

    @TempDir
    Path mediaDir;

    private String[] knownIds;

    @BeforeEach
    void setup() throws IOException {
        knownIds = new String[] {"R00001", "R00002"};
        write("price_items.txt", schemaItems(), headerItems());
        write("price_profile.txt", schemaProfile(), headerProfile());
        write("dietary_evidence.txt", schemaHalal(), headerHalal());
        write("menu_assets.txt", schemaAssets(), headerAssets());
        write("storefront_photos.txt", schemaPhotos(), headerPhotos());
        write("restaurant_contacts.txt", schemaContacts(), headerContacts());
        write("menus.txt", schemaMenus(), headerMenus());
    }

    @Test
    void loadsOutboundLinksAndDeduplicatesOnlyWithinAnOutlet() throws IOException {
        String header = "restaurantId|url|linkCategory|source|checkedAt|branchEvidence|approvalStatement";
        String social = "|OFFICIAL_SOCIAL_PAGE|source|UNKNOWN|match|approval";
        String delivery = "|DELIVERY_REFERENCE_ONLY|source|UNKNOWN|match|approval";
        String facebook = "https://web.facebook.com/outlet";
        write("social_pages.txt", "#schema=social_pages.v1|source=t", header,
                "R00001|" + facebook + social, "R00001|" + facebook + social,
                "R00002|" + facebook + social, "R00001|http://Instagram.com/outlet" + social,
                "R00001|https://www.tiktok.com/@outlet" + social,
                "R00001|https://facebook.com.example.org/outlet" + social,
                "bad field count", "R00001|javascript:alert(1)" + social,
                "R00001|https:/no-host" + social, "R00001|https://grab.com/order" + delivery,
                "R99999|https://www.facebook.com/unknown" + social);
        write("delivery_references.txt", "#schema=delivery_references.v1|source=t", header,
                "R00001|https://www.foodpanda.my/restaurant/item?opening_type=pickup" + delivery,
                "R00001|https://food.grab.com/my/en/restaurant/item" + delivery,
                "R00001|https://other.example.org/order" + delivery,
                "R00001|ftp://www.foodpanda.my/restaurant/item" + delivery);
        var loaded = loadAll();
        assertEquals(5, loaded.stats.socialRowsLoaded);
        assertEquals(5, loaded.stats.socialRowsRejected);
        assertEquals(3, loaded.stats.deliveryRowsLoaded);
        assertEquals(1, loaded.stats.deliveryRowsRejected);
        assertEquals(1, loaded.stats.totalOrphans);
        assertEquals("R00002", loaded.socialPages[1].restaurantId());
        assertEquals(facebook, loaded.socialPages[0].link().url());
        assertArrayEquals(new String[]{"FACEBOOK", "FACEBOOK", "INSTAGRAM", "TIKTOK", "OTHER"},
                java.util.Arrays.stream(loaded.socialPages).map(row -> row.link().platform()).toArray(String[]::new));
        assertArrayEquals(new String[]{"FOODPANDA", "GRAB", "OTHER"},
                java.util.Arrays.stream(loaded.deliveryListings).map(row -> row.link().platform()).toArray(String[]::new));
    }

    @Test
    void missingOutboundLinkFilesLoadAsEmpty() {
        var loaded = loadAll();
        assertEquals(0, loaded.socialPages.length);
        assertEquals(0, loaded.deliveryListings.length);
        assertEquals(0, loaded.stats.socialRowsRejected);
        assertEquals(0, loaded.stats.deliveryRowsRejected);
    }

    // ---- helpers: write a file with schema + header + rows ----

    private void write(String name, String schema, String header, String... rows)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(schema).append('\n').append(header).append('\n');
        for (int i = 0; i < rows.length; i++) {
            sb.append(rows[i]).append('\n');
        }
        try (PrintWriter w = new PrintWriter(dir.resolve(name).toFile(), "UTF-8")) {
            w.print(sb.toString());
        }
    }

    private String schemaItems() { return "#schema=price_items.v1|source=t"; }
    private String headerItems() {
        return "itemId|restaurantId|dishId|dishName|dishType|mealType|variantLabel"
                + "|portionClass|portionEvidence|servesPeople|priceSen|isPromo"
                + "|promoUntil|scope|scopeNote|sourceType|sourceRef|menuAssetId"
                + "|checkedAt|checkedBy";
    }

    private String itemRow(String itemId, String rid, String dishId, String variant,
                           String portionClass, String priceSen, String mealType) {
        return itemId + "|" + rid + "|" + dishId + "|Dish|"
                + "|" + mealType + "|" + variant + "|" + portionClass
                + "|LABELLED_ON_MENU|" + (portionClass.equals("SHARING") ? "2" : "")
                + "|" + priceSen + "|N||OUTLET||IN_PERSON_MENU|||2026-12-01|T";
    }

    private String schemaProfile() { return "#schema=price_profile.v1|source=t"; }
    private String headerProfile() {
        return "restaurantId|priceCompleteness|serviceChargeMode|serviceChargePct"
                + "|taxMode|taxPct|sourceRef|checkedAt|checkedBy|note";
    }

    private String schemaHalal() { return "#schema=dietary_evidence.v1|source=t"; }
    private String headerHalal() {
        return "evidenceId|restaurantId|halalStatus|sourceType|sourceRef|certificateNo"
                + "|issuingBody|validUntil|scope|checkedAt|checkedBy|note|originalTag"
                + "|evidenceStatus|reviewFlag";
    }

    private String schemaAssets() { return "#schema=menu_assets.v1|source=t"; }
    private String headerAssets() {
        return "assetId|restaurantId|menuVersion|pageIndex|pageTotal|assetType|path"
                + "|sourceType|sourceUrl|permission|displayMode|completeness"
                + "|branchScope|checkedAt|checkedBy|note";
    }

    private String schemaPhotos() { return "#schema=storefront_photos.v1|source=t"; }
    private String headerPhotos() {
        return "photoId|restaurantId|path|photographer|permission|captureDate"
                + "|branchVerified|privacyChecked|checkedBy|note";
    }

    private String schemaContacts() { return "#schema=restaurant_contacts.v1|source=t"; }
    private String headerContacts() {
        return "contactId|restaurantId|contactType|valueRaw|valueNormalized|scope"
                + "|sourceType|sourceRef|checkedAt|checkedBy";
    }

    private String schemaMenus() { return "#schema=menus.v2|source=t"; }
    private String headerMenus() {
        return "restaurantId|priceBasis|minRM|maxRM|minItemName|maxItemName|rangeScope"
                + "|sourceType|sourceRef|checkedAt|checkedBy";
    }

    private EnrichmentFileManager.EnrichmentData loadAll() {
        return new EnrichmentFileManager().loadAll(dir.toString(), mediaDir.toString(),
                knownIds, knownIds.length);
    }

    // ---- orphan and field-count rejection ----

    @Test
    void orphanPriceItemRejectedAndListed() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R99999", "R99999-D1", "Reg", "STANDARD_SINGLE", "900", "MAIN"));
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.priceItemsLoaded);
        assertEquals(1, d.stats.priceItemsRejected);
        assertEquals(1, d.stats.totalOrphans);
        assertEquals("R99999", d.stats.orphanIds[0], "the orphan id is listed");
    }

    @Test
    void wrongFieldCountRejected() throws IOException {
        write("restaurant_contacts.txt", schemaContacts(), headerContacts(),
                "C1|R00001|PHONE|0123456789", // 5 of 10 fields
                "C2|R00002|PHONE|0123456789|+60123456789|OUTLET|OSM|r|2026-12-01|T");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.contactsLoaded);
        assertEquals(1, d.stats.contactsRejected);
    }

    // ---- price_items rules ----

    @Test
    void wrongSchemaOrColumnOrderQuarantinesOnlyThatFile() throws IOException {
        write("price_items.txt", schemaItems(), headerItems().replace("mealType|variantLabel","variantLabel|mealType"),
                itemRow("I1","R00001","D1","R","STANDARD_SINGLE","900","MAIN"));
        write("price_profile.txt", schemaProfile().replace(".v1",".v2"), headerProfile());
        EnrichmentFileManager.EnrichmentData result = loadAll();
        assertEquals(0, result.itemCount);
        assertTrue(result.stats.invalidHeader[0]);
        assertTrue(result.stats.invalidHeader[1]);
    }

    @Test
    void validItemLoads() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "900", "MAIN"));
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceItemsLoaded);
        assertEquals(0, d.stats.priceItemsRejected);
    }

    @Test
    void sideRowLoadsWithoutSettingMainMealBand() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "500", "SIDE"));
        EnrichmentFileManager.EnrichmentData data = loadAll();
        assertEquals(1, data.itemCount);
        assertEquals(MenuItem.MEAL_SIDE, data.items[0].getMealType());
        assertArrayEquals(new String[] {"PX"},
                com.foodnotfound.service.PriceBandClassifier.rangeFromItems(data.items, data.itemCount));
    }

    @Test
    void duplicateVariantRejectedAndCounted() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "900", "MAIN"),
                itemRow("I2", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "950", "MAIN"));
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceItemsLoaded);
        assertEquals(1, d.stats.priceItemsRejected);
        assertEquals(1, d.stats.duplicateVariants);
        // Different prices on the duplicate -> PRICE_CONFLICT.
        assertEquals(1, d.stats.priceConflicts);
    }

    @Test
    void invalidPriceValuesRejected() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "0", "MAIN"),
                itemRow("I2", "R00001", "R00001-D2", "Reg", "STANDARD_SINGLE", "-500", "MAIN"),
                itemRow("I3", "R00001", "R00001-D3", "Reg", "STANDARD_SINGLE", "250000", "MAIN"),
                itemRow("I4", "R00001", "R00001-D4", "Reg", "STANDARD_SINGLE", "abc", "MAIN"));
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.priceItemsLoaded);
        assertEquals(4, d.stats.priceItemsRejected);
    }

    // ---- price_profile validation ----

    @Test
    void excludedWithoutPctRejected() throws IOException {
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00001|COMPLETE_MENU|EXCLUDED||UNKNOWN||r|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.priceProfilesLoaded);
        assertEquals(1, d.stats.priceProfilesRejected);
    }

    @Test
    void pctOnNonExcludedRejected() throws IOException {
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00001|COMPLETE_MENU|INCLUDED|10|UNKNOWN||r|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceProfilesRejected);
    }

    @Test
    void completeWithoutItemRowsRejected() throws IOException {
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00001|COMPLETE_MENU|UNKNOWN||UNKNOWN||r|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceProfilesRejected,
                "COMPLETE_MENU needs item rows");
    }

    @Test
    void validProfileWithItemsLoads() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "900", "MAIN"));
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00001|COMPLETE_MENU|EXCLUDED|10|ABSENT_VERIFIED||r|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceProfilesLoaded);
        assertEquals(0, d.stats.priceProfilesRejected);
    }

    // ---- menus.v2 range validation ----

    @Test
    void rangeWithoutItemNamesRejected() throws IOException {
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8.00|22.00||chicken chop|PARTIAL_ITEMS_RANGE|IN_PERSON|r|2026-12-01|T");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.menuRangesLoaded);
        assertEquals(1, d.stats.menuRangesRejected);
    }

    @Test
    void validRangeLoads() throws IOException {
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8.00|22.00|chicken rice|chicken chop|PARTIAL_ITEMS_RANGE|IN_PERSON|r|2026-12-01|T");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.menuRangesLoaded);
        assertEquals(2200, d.ranges[0].maxSen);
    }

    @Test
    void profilesRequireAcceptedEvidenceAndValidChargeFields() throws IOException {
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8|22|A|B|PARTIAL_ITEMS_RANGE|MENU|r|2026-12-01|T");
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00002|RANGE_ONLY|UNKNOWN||UNKNOWN||r|2026-12-01|T|",
                "R00001|RANGE_ONLY|UNKNOWN|0|UNKNOWN||r|2026-12-01|T|",
                "R00001|RANGE_ONLY|TYPO||UNKNOWN||r|2026-12-01|T|",
                "R00001|PARTIAL_MENU|UNKNOWN||UNKNOWN||r|2026-12-01|T|",
                "R00001|RANGE_ONLY|EXCLUDED||UNKNOWN||r|2026-12-01|T|",
                "R00001|RANGE_ONLY|UNKNOWN||UNKNOWN||r|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData result = loadAll();
        assertEquals(5, result.stats.priceProfilesRejected);
        assertEquals(1, result.profileCount);
    }

    @Test
    void allSevenFilesReportValidMalformedAndOrphanRows() throws IOException {
        Files.write(mediaDir.resolve("front.jpg"), new byte[]{1});
        String[] names = {"price_items","price_profile","dietary_evidence","menu_assets",
                "storefront_photos","restaurant_contacts","menus"};
        String[] rows = {
                itemRow("I1", "R00001", "D1", "R", "STANDARD_SINGLE", "900", "MAIN"),
                "R00001|COMPLETE_MENU|UNKNOWN||UNKNOWN||r|2026-12-01|T|",
                "E1|R00001|HALAL_INDICATED|OSM_TAG|ref||||OUTLET|2026-12-01|T||yes|OSM_TAG_SUPPORTED|",
                "A1|R00001|v1|1|1|LINK||OFFICIAL_SITE|https://example.org|LINK_ONLY|OFFICIAL_LINK|PARTIAL|OUTLET|2026-12-01|T|",
                "P1|R00001|front.jpg|Team|LICENSED|2026-12-01|true|true|T|",
                "C1|R00001|PHONE|0123|0123|OUTLET|MENU|r|2026-12-01|T",
                "R00001|MEAL|9|9|Dish|Dish|PARTIAL_ITEMS_RANGE|MENU|r|2026-12-01|T"};
        for (int i = 0; i < names.length; i++) {
            Files.writeString(dir.resolve(names[i] + ".txt"), rows[i] + "\nwrong\n"
                    + rows[i].replace("R00001", "orphan" + i) + "\n", java.nio.file.StandardOpenOption.APPEND);
        }
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertArrayEquals(new int[]{1,1,1,1,1,1,1}, new int[]{d.itemCount,d.profileCount,d.halalCount,
                d.menuAssetCount,d.photoCount,d.contactCount,d.rangeCount});
        assertArrayEquals(new int[]{1,1,1,1,1,1,1,0,0}, d.stats.rejectedFieldCount);
        assertArrayEquals(new int[]{1,1,1,1,1,1,1,0,0}, d.stats.orphansByFile);
        assertEquals(7, d.stats.orphanCount);
    }

    @Test
    void missingRangeEndpointOrPriceAboveMaximumBlocksBudgetEvidence() throws IOException {
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8|22|A|B|PARTIAL_ITEMS_RANGE|MENU|r|2026-12-01|T",
                "R00002|MEAL|8|22|A|B|PARTIAL_ITEMS_RANGE|MENU|r|2026-12-01|T");
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "D1", "R", "STANDARD_SINGLE", "2201", "MAIN"),
                itemRow("I2", "R00002", "D2", "R", "STANDARD_SINGLE", "900", "MAIN"),
                itemRow("I3", "R00002", "D3", "R", "STANDARD_SINGLE", "", "MAIN"));
        EnrichmentFileManager.EnrichmentStats stats = loadAll().stats;
        assertEquals(1, stats.unpriced);
        assertEquals(2, stats.priceConflicts);
        assertTrue(stats.hasPriceConflict("R00001"));
        assertTrue(stats.hasPriceConflict("R00002"));
    }

    // ---- media path validation ----

    @Test
    void absolutePathRejected() throws IOException {
        write("storefront_photos.txt", schemaPhotos(), headerPhotos(),
                "P1|R00001|C:/photos/store.jpg|Team|TEAM_TAKEN_WITH_PERMISSION|2026-12-01|true|true|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.storefrontPhotosLoaded);
        assertEquals(1, d.stats.storefrontPhotosRejected);
    }

    @Test
    void dotDotEscapeRejected() throws IOException {
        write("storefront_photos.txt", schemaPhotos(), headerPhotos(),
                "P1|R00001|../secret.jpg|Team|TEAM_TAKEN_WITH_PERMISSION|2026-12-01|true|true|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.storefrontPhotosRejected);
    }

    @Test
    void missingPermissionForcesOfficialLink() throws IOException {
        // LINK_ONLY permission cannot host: displayMode forced to OFFICIAL_LINK.
        write("menu_assets.txt", schemaAssets(), headerAssets(),
                "A1|R00001|v1|1|1|IMAGE|menus/R00001/v1/1.jpg|OFFICIAL_SITE|https://x|LINK_ONLY|HOSTED_MEDIA|COMPLETE|OUTLET|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.menuAssetsLoaded, "the row loads");
        assertEquals(MenuAsset.DISPLAY_LINK, d.menuAssets[0].getDisplayMode(),
                "hosting refused without a hosting permission");
    }

    @Test
    void hostedMediaWithFileAndPermission() throws IOException {
        // Create the file inside mediaDir so hosting is allowed.
        Path page = mediaDir.resolve("menus/R00001/v1/1.jpg");
        Files.createDirectories(page.getParent());
        Files.write(page, new byte[] {1, 2, 3});
        write("menu_assets.txt", schemaAssets(), headerAssets(),
                "A1|R00001|v1|1|1|IMAGE|menus/R00001/v1/1.jpg|IN_PERSON||TEAM_TAKEN_WITH_PERMISSION|HOSTED_MEDIA|COMPLETE|OUTLET|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(MenuAsset.DISPLAY_HOSTED, d.menuAssets[0].getDisplayMode());
    }

    @Test
    void pagesOrderedByIndex() throws IOException {
        write("menu_assets.txt", schemaAssets(), headerAssets(),
                "A2|R00001|v1|2|2|IMAGE|menus/R00001/v1/2.jpg|IN_PERSON||TEAM_TAKEN_WITH_PERMISSION|OFFICIAL_LINK|COMPLETE|OUTLET|2026-12-01|T|",
                "A1|R00001|v1|1|2|IMAGE|menus/R00001/v1/1.jpg|IN_PERSON||TEAM_TAKEN_WITH_PERMISSION|OFFICIAL_LINK|COMPLETE|OUTLET|2026-12-01|T|");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(2, d.stats.menuAssetsLoaded);
        assertEquals("A1", d.menuAssets[0].getAssetId(), "page 1 first");
        assertEquals("A2", d.menuAssets[1].getAssetId());
    }

    // ---- item vs range conflicts ----

    @Test
    void itemOutsideRangeIsConflict() throws IOException {
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1", "R00001", "R00001-D1", "Reg", "STANDARD_SINGLE", "500", "MAIN"));
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8.00|22.00|chicken rice|chicken chop|PARTIAL_ITEMS_RANGE|IN_PERSON|r|2026-12-01|T");
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(1, d.stats.priceConflicts, "item 500 below the 800 floor");
        assertTrue(d.stats.conflictNotes[0].contains("PRICE_CONFLICT"));
    }

    @Test
    void itemsWinOverRangeForBands() {
        // Item rows exist for R00001: bands come from them, not the range.
        MenuItem[] items = {
                new MenuItem("I1", "R00001", "R00001-D1", "Nasi", "", "MAIN", "Reg",
                        "STANDARD_SINGLE", "LABELLED_ON_MENU", "", 900, false, "",
                        "OUTLET", "", "IN_PERSON_MENU", "", "", "2026-12-01", "T")};
        assertArrayEquals(new String[] {"P1"},
                com.foodnotfound.service.PriceBandClassifier.rangeFromItems(items, 1));
    }

    @Test
    void reExportSafetyEnrichmentFilesUntouched() throws Exception {
        Path copy = Files.createDirectory(dir.resolve("data"));
        String[] inputs = {"candidates_identified.txt", "cuisine_mapping.txt", "name_keyword_mapping.txt",
                "destination_zones.txt", "data_quality_report.txt"};
        for (String name : inputs) Files.copy(Path.of("..", "data", name), copy.resolve(name));
        String[] names = {"price_items.txt", "price_profile.txt", "menus.txt", "menu_assets.txt",
                "storefront_photos.txt", "restaurant_contacts.txt", "dietary_evidence.txt"};
        byte[][] before = new byte[names.length][];
        for (int i = 0; i < names.length; i++) {
            Path target = Files.copy(dir.resolve(names[i]), copy.resolve(names[i]));
            Files.writeString(target, "synthetic evidence " + i + "\n", java.nio.file.StandardOpenOption.APPEND);
            before[i] = Files.readAllBytes(target);
        }
        Path classes = Path.of(com.foodnotfound.util.DatasetImporter.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classes.toString(), "com.foodnotfound.util.DatasetImporter", "--classify-and-export")
                .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("export.log").toFile()).start();
        assertEquals(0, process.waitFor(), () -> "Exporter failed in " + dir);
        assertTrue(Files.size(copy.resolve("restaurants.txt")) > 0);
        for (int i = 0; i < names.length; i++) {
            assertArrayEquals(before[i], Files.readAllBytes(copy.resolve(names[i])), names[i]);
        }
    }

    @Test
    void detailUsesRangesThenItemsAndSuppressesConflictingPrices() throws IOException {
        write("menus.txt", schemaMenus(), headerMenus(),
                "R00001|MEAL|8|22|Dish|Dish|PARTIAL_ITEMS_RANGE|MENU|r|2026-12-01|T");
        write("price_profile.txt", schemaProfile(), headerProfile(),
                "R00001|RANGE_ONLY|EXCLUDED|10|UNKNOWN||r|2026-12-01|T|");
        com.foodnotfound.service.EnrichmentService service = new com.foodnotfound.service.EnrichmentService(null);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "data", loadAll());
        var range = service.enrichmentFor("R00001").getPrice();
        assertArrayEquals(new String[]{"P1","P2","P3"}, range.bands);
        assertEquals("CHARGES_NOT_CONFIRMED", range.chargeStatus);
        assertEquals(8.0, range.minRM);
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1","R00001","D1","regular","STANDARD_SINGLE","800","MAIN"),
                itemRow("I2","R00001","D1","large","SHARING","2200","MAIN"));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "data", loadAll());
        assertArrayEquals(new String[]{"P1"}, service.enrichmentFor("R00001").getPrice().bands);
        write("price_items.txt", schemaItems(), headerItems(),
                itemRow("I1","R00001","D1","regular","STANDARD_SINGLE","2300","MAIN"));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "data", loadAll());
        var conflict = service.enrichmentFor("R00001").getPrice();
        assertEquals("PRICE_CONFLICT", conflict.reviewFlag);
        assertArrayEquals(new String[]{"PX"}, conflict.bands);
        assertNull(conflict.minRM);
    }

    @Test
    void reportedHalalConflictsIdentifyContradictedRow() throws IOException {
        write("dietary_evidence.txt", schemaHalal(), headerHalal(),
                "E1|R00001|HALAL_INDICATED|MENU_CONTENT|ref||||OUTLET|2026-12-01|T||||",
                "E2|R00001|NON_HALAL|OSM_TAG|ref||||OUTLET|2026-12-01|T||no|OSM_TAG_SUPPORTED|");
        EnrichmentFileManager.EnrichmentStats stats = loadAll().stats;
        assertEquals(1, stats.conflictsByFile[2]);
        assertEquals("CONFLICT_REVIEW R00001 E2 vs E1", stats.halalReviewNotes[0]);
    }

    @Test
    void missingFilesLoadEmpty() {
        // Delete everything: all files absent -> empty data, no exception.
        File[] files = dir.toFile().listFiles();
        if (files != null) {
            for (int i = 0; i < files.length; i++) {
                files[i].delete();
            }
        }
        EnrichmentFileManager.EnrichmentData d = loadAll();
        assertEquals(0, d.stats.priceItemsLoaded);
        assertEquals(0, d.stats.halalRowsLoaded);
        assertNull(d.stats.orphanIds.length == 0 ? null : d.stats.orphanIds[0]);
    }
}
