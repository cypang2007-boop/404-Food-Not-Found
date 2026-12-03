package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.pipeline.RestaurantClassifier;
import com.foodnotfound.pipeline.RestaurantClassifier.Classification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Phase 3c tests for RestaurantClassifier (plan Section 14.3 rules 1-12, A17).
 * The mapping files are written into a temp dir per test (the real files under
 * data/ stay untouched - this is a dry-run phase).
 */
class RestaurantClassifierTest {

    private static final String CUISINE_MAPPING =
            "#schema=cuisine_mapping.v3\n"
            + "rawTag|cuisineLabel|categoryIds|mealTypes|dishTypes|ruleId|specificity\n"
            + "malaysian|Malaysian|C01|MAIN||M01|SPECIFIC\n"
            + "mamak|Mamak|C01|MAIN||M03|SPECIFIC\n"
            + "chinese|Chinese|C01|MAIN||M05|GENERIC\n"
            + "indian|Indian|C01|MAIN||M06|GENERIC\n"
            + "japanese|Japanese|C05|MAIN||M10|SPECIFIC\n"
            + "korean|Korean|C05|MAIN||M11|SPECIFIC\n"
            + "thai|Thai|C05|MAIN||M12|SPECIFIC\n"
            + "western|Western|C02|MAIN||M20|GENERIC\n"
            + "burger|Burger|C02|MAIN|BURGER|M26|SPECIFIC\n"
            + "pizza|Pizza|C02|MAIN|PIZZA|M27|SPECIFIC\n"
            + "chicken|||MAIN|CHICKEN|M31|SPECIFIC\n"
            + "noodle|||MAIN|NOODLES|M32|SPECIFIC\n"
            + "coffee_shop|Coffee|C06|DRINK||M50|SPECIFIC\n"
            + "bubble_tea|Bubble tea|C06|DRINK||M52|SPECIFIC\n"
            + "ice_cream|Ice cream|C06;C04|DESSERT||M54|SPECIFIC\n"
            + "dessert|Dessert|C04|DESSERT||M60|SPECIFIC\n"
            + "cake|Cake|C04|DESSERT|CAKE|M61|SPECIFIC\n"
            + "sichuan|Sichuan|C05|MAIN||M70|SPECIFIC\n"
            + "sushi|Japanese|C05|MAIN|SUSHI|M29|SPECIFIC\n"
            + "ramen|Japanese|C05|MAIN|NOODLES|M29|SPECIFIC\n"
            + "pasta||C02|MAIN|PASTA|M28|SPECIFIC\n"
            + "tea||C06|DRINK||M51|SPECIFIC\n"
            + "indonesian|Indonesian||||M40|SPECIFIC\n"
            + "asian|Asian||||M42|GENERIC\n"
            + "barbecue|||MAIN|BARBECUE|M44|SPECIFIC\n"
            + "seafood|||MAIN|SEAFOOD|M41|SPECIFIC\n"
            + "steak||C02|MAIN|STEAK|M25|SPECIFIC\n"
            + "noodles|||MAIN|NOODLES|M32|SPECIFIC\n";

    private static final String KEYWORD_MAPPING =
            "#schema=name_keyword_mapping.v1\n"
            + "ruleId|keyword|dimension|label|categoryIds|mealTypes|dishTypes|action\n"
            + "N01|sushi|cuisine|Japanese|C05|MAIN|SUSHI|APPLY\n"
            + "N02|ramen|cuisine|Japanese|C05|MAIN|NOODLES|APPLY\n"
            + "N03|mamak|cuisine|Mamak|C01|MAIN||APPLY\n"
            + "N05|burger|cuisine|Burger|C02|MAIN|BURGER|APPLY\n"
            + "N10|coffee|cuisine|Coffee|C06|DRINK||APPLY\n"
            + "N09|thai|cuisine|Thai|C05|MAIN||REPORT_ONLY\n"
            + "N18|nasi kandar|cuisine|Mamak|C01|MAIN||APPLY\n"
            + "N19|kopitiam|cuisine||C01|||APPLY\n"
            + "N20|tom yam|cuisine|Thai|C05|MAIN|TOMYAM|APPLY\n"
            + "N21|tomyam|cuisine|Thai|C05|MAIN|TOMYAM|APPLY\n"
            + "N22|bakery|format|Bakery|S_BAKERY|||APPLY\n"
            + "R09|restoran|cuisine|||MAIN||REPORT_ONLY\n"
            + "R01|nasi kandar|cuisine||C01|MAIN||REPORT_ONLY\n";

    private static Path cuisineFile;
    private static Path keywordFile;
    private static RestaurantClassifier classifier;

    @BeforeAll
    static void setup(@TempDir Path dir) throws IOException {
        cuisineFile = write(dir, "cuisine.txt", CUISINE_MAPPING);
        keywordFile = write(dir, "keywords.txt", KEYWORD_MAPPING);
        classifier = new RestaurantClassifier(cuisineFile.toString(), keywordFile.toString());
    }

    private static Path write(Path dir, String name, String content) throws IOException {
        Path p = dir.resolve(name);
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    private static OsmCandidate outlet(String name, String amenity, String shop, String cuisineEscaped) {
        // Parameter order: type, id, lat, lon, coordBasis, name, altNames, brand,
        // amenity, shop, cuisineRaw, dietHalal, dietVegetarian, address,
        // openingHoursRaw, website, checkDate.
        return new OsmCandidate("node", 900000001, 3.10, 101.60,
                OsmCandidate.COORD_BASIS_NODE, name, "", "", amenity, shop,
                cuisineEscaped, "", "", "", "", "", "");
    }

    private static boolean hasCat(Classification cl, String cat) {
        for (int i = 0; i < cl.categoryIds.length; i++) {
            if (cl.categoryIds[i].equals(cat)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCuisine(Classification cl, String label) {
        for (int i = 0; i < cl.cuisines.length; i++) {
            if (cl.cuisines[i].equals(label)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void multiValueCuisineMapsToBoth() {
        // "japanese;noodle" -> Japanese cuisine + NOODLES dish (noodle is a
        // dish-only row in v3: no cuisine label), C05, OSM_TAG_SUPPORTED.
        Classification cl = classifier.classify(outlet("Test Shop", "restaurant", "", "japanese;noodle"));
        assertTrue(hasCuisine(cl, "Japanese"));
        assertTrue(hasCat(cl, "C05"));
        assertEquals(1, cl.cuisines.length, "noodle contributes a dish, not a cuisine");
        assertEquals(RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED, cl.cuisineEvidence[0]);
        boolean hasNoodlesDish = false;
        for (int i = 0; i < cl.dishTypes.length; i++) {
            if ("NOODLES".equals(cl.dishTypes[i])) {
                hasNoodlesDish = true;
            }
        }
        assertTrue(hasNoodlesDish, "NOODLES dish type present");
    }

    @Test
    void escapedMultiValueTagDecodesCorrectly() {
        // TxtCodec escapes ';' as "\s" in the stored file: "japanese\snoodle".
        Classification cl = classifier.classify(outlet("Test Shop", "restaurant", "", "japanese\\snoodle"));
        assertTrue(hasCuisine(cl, "Japanese"), "the escaped ; decodes to a list separator");
        boolean hasNoodlesDish = false;
        for (int i = 0; i < cl.dishTypes.length; i++) {
            if ("NOODLES".equals(cl.dishTypes[i])) {
                hasNoodlesDish = true;
            }
        }
        assertTrue(hasNoodlesDish, "second tag decoded too");
    }

    @Test
    void cafeGetsC06AndSCafeNoMealAssumed() {
        Classification cl = classifier.classify(outlet("Kafe Kopi", "cafe", "", ""));
        assertTrue(hasCat(cl, "C06"));
        assertTrue(hasCat(cl, "S_CAFE"));
        // No meals assumed: mealTypes gets DRINK only with coffee/tea evidence.
        boolean hasDrink = false;
        for (int i = 0; i < cl.mealTypes.length; i++) {
            if ("DRINK".equals(cl.mealTypes[i])) hasDrink = true;
            else if ("MAIN".equals(cl.mealTypes[i])) {
                assertTrue(false, "cafe must not assume MAIN meals");
            }
        }
        assertFalse(hasDrink, "no coffee tag -> no DRINK either");
        assertEquals(RestaurantClassifier.EST_CAFE, cl.establishmentType);
    }

    @Test
    void burgerAloneIsC02Only() {
        Classification cl = classifier.classify(outlet("Burger Shack", "", "", "burger"));
        assertTrue(hasCat(cl, "C02"));
        assertFalse(hasCat(cl, "C03"), "a burger tag alone never gives C03");
    }

    @Test
    void burgerPlusFastFoodGivesC02AndC03() {
        Classification cl = classifier.classify(outlet("Burger Shack", "fast_food", "", "burger"));
        assertTrue(hasCat(cl, "C02"));
        assertTrue(hasCat(cl, "C03"), "C03 comes from amenity=fast_food");
        assertEquals(RestaurantClassifier.EST_QUICK_SERVICE, cl.establishmentType);
    }

    @Test
    void genericChineseIndianGoToC01WithLabelUnchanged() {
        Classification cl = classifier.classify(outlet("Restoran X", "restaurant", "", "chinese"));
        assertTrue(hasCat(cl, "C01"), "browsing convention per revised D3");
        assertTrue(hasCuisine(cl, "Chinese"), "cuisine label stays Chinese");
        assertEquals(RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED, cl.cuisineEvidence[0]);
        Classification cl2 = classifier.classify(outlet("Curry House", "restaurant", "", "indian"));
        assertTrue(hasCat(cl2, "C01"));
        assertTrue(hasCuisine(cl2, "Indian"), "never relabelled as Malaysian");
    }

    @Test
    void sichuanOutranksGenericChinese() {
        // "chinese;sichuan": both mapped; the more specific Sichuan wins the
        // primary category because... rule 10 priority is C01 before C05, so the
        // PRIMARY is C01; the spec's point is the specific tag is RECORDED.
        Classification cl = classifier.classify(outlet("Sze Chuan", "restaurant", "", "chinese;sichuan"));
        assertTrue(hasCuisine(cl, "Sichuan"), "specific tag recorded");
        assertTrue(hasCuisine(cl, "Chinese"));
        assertTrue(hasCat(cl, "C05"), "Sichuan mapping provides C05");
        assertTrue(hasCat(cl, "C01"), "generic chinese still provides C01");
    }

    @Test
    void dessertCakeGoToC04() {
        Classification cl = classifier.classify(outlet("Sweet Tooth", "", "", "dessert;cake"));
        assertTrue(hasCat(cl, "C04"));
        assertTrue(hasCuisine(cl, "Dessert"));
    }

    @Test
    void bakeryOnlyIsSBakery() {
        Classification cl = classifier.classify(outlet("Peach Delight", "", "bakery", ""));
        assertTrue(hasCat(cl, "S_BAKERY"));
        assertFalse(hasCat(cl, "C04"), "C04 needs dessert/cake evidence, not bakery alone");
        assertEquals(RestaurantClassifier.EST_BAKERY, cl.establishmentType);
    }

    @Test
    void nameSushiNoTagsIsNameInferred() {
        Classification cl = classifier.classify(outlet("Sushi Tei Bangsar", "", "", ""));
        assertTrue(hasCuisine(cl, "Japanese"));
        assertEquals(RestaurantClassifier.EVIDENCE_NAME_INFERRED, cl.cuisineEvidence[0]);
        assertTrue(hasCat(cl, "C05"));
        assertTrue(cl.nameHints.length >= 1, "ruleId:keyword recorded");
        assertEquals("N01:sushi", cl.nameHints[0]);
    }

    @Test
    void explicitJapaneseTagBeatsName() {
        Classification cl = classifier.classify(outlet("Sushi Japanese Place", "", "", "japanese"));
        assertEquals(RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED, cl.cuisineEvidence[0]);
    }

    @Test
    void nameKeywordNeverOverridesTag() {
        // Tag says western; name says sushi: the tag wins, no Japanese label.
        Classification cl = classifier.classify(outlet("Sushi Western", "restaurant", "", "western"));
        assertTrue(hasCuisine(cl, "Western"));
        assertFalse(hasCuisine(cl, "Japanese"), "name keyword must not override a tag");
    }

    @Test
    void nameNeverYieldsHalalPriceOrTaste() {
        Classification cl = classifier.classify(outlet("Halal Delicious Sweet Nasi Kandar", "restaurant", "", ""));
        assertEquals(0, cl.factualTags.length, "no HALAL tag without diet:halal=yes");
        assertEquals(1, cl.priceBandIds.length);
        assertEquals("PX", cl.priceBandIds[0], "price stays unknown");
    }

    @Test
    void nasiKandarNameNowAppliesMamakC01() {
        // R2 2.2: nasi kandar is promoted to APPLY (N18): Mamak C01, NAME_INFERRED.
        Classification cl = classifier.classify(outlet("Nasi Kandar JMT", "restaurant", "", ""));
        assertTrue(hasCuisine(cl, "Mamak"));
        assertTrue(hasCat(cl, "C01"));
        assertEquals(RestaurantClassifier.EVIDENCE_NAME_INFERRED, cl.cuisineEvidence[0]);
        assertTrue(cl.nameHints.length >= 1, "N18 hint recorded");
    }

    @Test
    void nasiKandarNameDoesNotOverrideRealTag() {
        // A real cuisine tag always wins over the name keyword.
        Classification cl = classifier.classify(outlet("Nasi Kandar X", "restaurant", "", "chinese"));
        assertTrue(hasCuisine(cl, "Chinese"), "the tag wins");
        assertFalse(hasCuisine(cl, "Mamak"), "name keyword does not override a tag");
        assertEquals(0, cl.nameHints.length, "hint not applied when a tag exists");
    }

    @Test
    void factualTagsOnlyFromDietTags() {
        OsmCandidate c = new OsmCandidate("node", 900000002, 3.10, 101.60,
                OsmCandidate.COORD_BASIS_NODE, "Mamak Corner", "", "", "restaurant", "",
                "mamak", "yes", "yes", "", "", "", "");
        Classification cl = classifier.classify(c);
        assertEquals(2, cl.factualTags.length);
        assertEquals(RestaurantClassifier.TAG_HALAL_OSM, cl.factualTags[0]);
        assertEquals(RestaurantClassifier.TAG_VEGETARIAN_OSM, cl.factualTags[1]);
    }

    @Test
    void primaryCategoryStrongestEvidenceThenPriority() {
        // fast_food (C03) + burger tag (C02): both OSM_TAG_SUPPORTED; priority
        // C02 (3) before C03 (4) -> primary C02.
        Classification cl = classifier.classify(outlet("Burger K", "fast_food", "", "burger"));
        assertEquals("C02", cl.primaryCategoryId);
        assertEquals(RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED, cl.primaryCategoryEvidence);
    }

    @Test
    void nameInferredPrimaryOnlyWhenNothingStronger() {
        Classification cl = classifier.classify(outlet("Sushi Place", "", "", ""));
        assertEquals("C05", cl.primaryCategoryId);
        assertEquals(RestaurantClassifier.EVIDENCE_NAME_INFERRED, cl.primaryCategoryEvidence);
    }

    @Test
    void nothingMatchedStaysUnknownInAllFood() {
        Classification cl = classifier.classify(outlet("Some Random Shop", "restaurant", "", "unknown_tag_xyz"));
        assertEquals(0, cl.categoryIds.length);
        assertEquals(0, cl.cuisines.length);
        assertEquals("", cl.primaryCategoryId);
        assertEquals(RestaurantClassifier.EST_RESTAURANT, cl.establishmentType);
    }

    @Test
    void unmappedTagCountedNotGuessed() {
        classifier.classify(outlet("Weird Shop", "restaurant", "", "fusion_exotic"));
        String[] unmapped = classifier.getUnmappedTags();
        boolean found = false;
        for (int i = 0; i < unmapped.length; i++) {
            if ("fusion_exotic".equals(unmapped[i])) {
                found = true;
            }
        }
        assertTrue(found, "unmapped tag is counted for the report");
    }

    // ---------- R2 tests (spec 2.1 - 2.4) ----------

    @Test
    void sushiAndRamenTagsMapToJapaneseC05() {
        Classification cl = classifier.classify(outlet("Test", "restaurant", "", "sushi"));
        assertTrue(hasCuisine(cl, "Japanese"));
        assertTrue(hasCat(cl, "C05"));
        boolean hasSushiDish = false;
        for (int i = 0; i < cl.dishTypes.length; i++) {
            if ("SUSHI".equals(cl.dishTypes[i])) hasSushiDish = true;
        }
        assertTrue(hasSushiDish, "SUSHI dish from the tag");
        Classification cl2 = classifier.classify(outlet("Test", "restaurant", "", "ramen"));
        assertTrue(hasCuisine(cl2, "Japanese"));
        assertTrue(hasCat(cl2, "C05"));
    }

    @Test
    void pastaGivesC02DishNoItalianLabel() {
        Classification cl = classifier.classify(outlet("Test", "restaurant", "", "pasta"));
        assertTrue(hasCat(cl, "C02"));
        assertEquals(0, cl.cuisines.length, "no Italian label invented");
        boolean hasPastaDish = false;
        for (int i = 0; i < cl.dishTypes.length; i++) {
            if ("PASTA".equals(cl.dishTypes[i])) hasPastaDish = true;
        }
        assertTrue(hasPastaDish, "PASTA dish present");
    }

    @Test
    void indonesianIsLabelOnlyNoCategory() {
        Classification cl = classifier.classify(outlet("Test", "restaurant", "", "indonesian"));
        assertTrue(hasCuisine(cl, "Indonesian"));
        assertEquals(0, cl.categoryIds.length, "V5: reviewed, not forced");
    }

    @Test
    void asianBarbecueChickenNoodleSeafoodStayIndependent() {
        // asian: label only (GENERIC); barbecue: dish only; chicken: dish only;
        // noodle: dish only; seafood: dish + MAIN. No origin, no category.
        Classification cl = classifier.classify(outlet("Test", "restaurant", "", "asian;barbecue;chicken;noodle;seafood"));
        assertTrue(hasCuisine(cl, "Asian"));
        assertEquals(1, cl.cuisines.length, "only asian carries a label");
        assertEquals(0, cl.categoryIds.length, "no category from these tags");
        String expectedDishes = "BARBECUE CHICKEN NOODLES SEAFOOD";
        for (String dish : new String[] {"BARBECUE", "CHICKEN", "NOODLES", "SEAFOOD"}) {
            boolean found = false;
            for (int i = 0; i < cl.dishTypes.length; i++) {
                if (dish.equals(cl.dishTypes[i])) found = true;
            }
            assertTrue(found, expectedDishes + " dish present");
        }
        boolean hasMain = false;
        for (int i = 0; i < cl.mealTypes.length; i++) {
            if ("MAIN".equals(cl.mealTypes[i])) hasMain = true;
        }
        assertTrue(hasMain, "seafood carries MAIN");
    }

    @Test
    void kopitiamNameGivesC01Only() {
        Classification cl = classifier.classify(outlet("Kopitiam Lama", "restaurant", "", ""));
        assertTrue(hasCat(cl, "C01"));
        assertEquals(1, cl.categoryIds.length, "C01 only, no cuisine claim");
        assertEquals(0, cl.cuisines.length, "no cuisine label invented");
    }

    @Test
    void tomYamNameNoTagGivesThaiC05NameInferred() {
        Classification cl = classifier.classify(outlet("Restoran Tom Yam Sedap", "restaurant", "", ""));
        assertTrue(hasCuisine(cl, "Thai"));
        assertTrue(hasCat(cl, "C05"));
        assertEquals(RestaurantClassifier.EVIDENCE_NAME_INFERRED, cl.cuisineEvidence[0]);
        boolean hasDish = false;
        for (int i = 0; i < cl.dishTypes.length; i++) {
            if ("TOMYAM".equals(cl.dishTypes[i])) hasDish = true;
        }
        assertTrue(hasDish, "TOMYAM dish from the name keyword");
    }

    @Test
    void tomYamNameWithMalaysianTagStaysMalaysian() {
        Classification cl = classifier.classify(outlet("Restoran Tom Yam Sedap", "restaurant", "", "malaysian"));
        assertTrue(hasCuisine(cl, "Malaysian"), "the tag wins");
        assertFalse(hasCuisine(cl, "Thai"));
        assertTrue(hasCat(cl, "C01"));
        assertEquals(0, cl.nameHints.length, "name hint not applied when a tag exists");
    }

    @Test
    void tomyamSingleWordNameAlsoApplies() {
        Classification cl = classifier.classify(outlet("Tomyam Corner", "restaurant", "", ""));
        assertTrue(hasCuisine(cl, "Thai"));
        assertTrue(hasCat(cl, "C05"));
    }

    @Test
    void bakeryNameOnRestaurantGivesSBakeryNotC04() {
        // A restaurant named "...Bakery..." (not shop=bakery) -> S_BAKERY only.
        Classification cl = classifier.classify(outlet("Ali Bakery House", "restaurant", "", ""));
        assertTrue(hasCat(cl, "S_BAKERY"));
        assertFalse(hasCat(cl, "C04"), "no dessert category from a bakery name");
    }

    @Test
    void bakeryNameNotAppliedOnExistingShopBakery() {
        // shop=bakery already gives S_BAKERY via the tag; the name rule skips.
        Classification cl = classifier.classify(outlet("Sweet Bakery", "", "bakery", ""));
        assertTrue(hasCat(cl, "S_BAKERY"));
        assertEquals(0, cl.nameHints.length, "N22 skipped: stronger establishment evidence exists");
    }

    @Test
    void thaiNameIsReportOnlyNotApplied() {
        // "Restoran Hock Thai": the thai keyword is REPORT_ONLY now.
        Classification cl = classifier.classify(outlet("Restoran Hock Thai", "restaurant", "", ""));
        assertFalse(hasCuisine(cl, "Thai"), "thai name keyword never applied");
        assertEquals(0, cl.nameHints.length);
    }

    // ---------- R2 spec 2.4: primary-category specificity ----------

    @Test
    void sichuanOutranksGenericChineseForPrimary() {
        // chinese (GENERIC, C01) + sichuan (SPECIFIC, C05): primary = C05,
        // but BOTH C01 and C05 stay in categoryIds.
        Classification cl = classifier.classify(outlet("Sze Chuan", "restaurant", "", "chinese;sichuan"));
        assertEquals("C05", cl.primaryCategoryId, "SPECIFIC beats GENERIC for the primary");
        assertTrue(hasCat(cl, "C01") && hasCat(cl, "C05"), "multi-category membership preserved");
    }

    @Test
    void genericChineseAlonePrimaryIsC01() {
        Classification cl = classifier.classify(outlet("Restoran X", "restaurant", "", "chinese"));
        assertEquals("C01", cl.primaryCategoryId);
    }

    @Test
    void malaysianJapanesePrimaryByPriorityWithinSpecific() {
        // Both SPECIFIC, both OSM_TAG_SUPPORTED: priority order C01 before C05.
        Classification cl = classifier.classify(outlet("Test", "restaurant", "", "malaysian;japanese"));
        assertEquals("C01", cl.primaryCategoryId, "priority within SPECIFIC level");
        assertTrue(hasCat(cl, "C05"));
    }

    @Test
    void nameInferredNeverBeatsTagForPrimary() {
        // Tag: chinese (C01, OSM_TAG_SUPPORTED); name: sushi (C05, NAME_INFERRED).
        Classification cl = classifier.classify(outlet("Sushi Chinese Place", "restaurant", "", "chinese"));
        assertEquals("C01", cl.primaryCategoryId, "tag evidence beats name inference");
        assertEquals(RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED, cl.primaryCategoryEvidence);
    }

    // ---------- R2 fix: malformed mapping rows are rejected and counted ----------

    @Test
    void malformedCuisineRowRejectedAndCounted(@TempDir java.nio.file.Path dir) throws IOException {
        // 6 fields instead of 7: the row is rejected, never silently mis-parsed
        // (the R2 defect put rule IDs like M40 into dishTypes). The bad row
        // uses a tag with NO valid row, so the rejection is directly visible.
        String bad = CUISINE_MAPPING
                + "fusion|Fusion|||M99|SPECIFIC\n"; // 6 fields
        java.nio.file.Path p = write(dir, "cuisine_bad.txt", bad);
        RestaurantClassifier c = new RestaurantClassifier(p.toString(), keywordFile.toString());
        assertEquals(1, c.getMalformedCuisineRows(), "the shifted row is rejected and counted");
        // And it was NOT loaded: fusion maps to nothing.
        Classification cl = c.classify(outlet("Test", "restaurant", "", "fusion"));
        assertEquals(0, cl.cuisines.length, "the rejected row is not applied");
    }

    @Test
    void malformedKeywordRowRejectedAndCounted(@TempDir java.nio.file.Path dir) throws IOException {
        // 7 fields instead of 8: rejected and counted, never mis-parsed.
        String bad = KEYWORD_MAPPING
                + "R09|restoran|cuisine||MAIN||REPORT_ONLY\n"; // 7 fields
        java.nio.file.Path p = write(dir, "keywords_bad.txt", bad);
        RestaurantClassifier c = new RestaurantClassifier(cuisineFile.toString(), p.toString());
        assertEquals(1, c.getMalformedKeywordRows(), "the shifted row is rejected and counted");
    }

    @Test
    void realMappingFilesHaveNoMalformedRows() {
        // Integration: the real data/ files (after the R2 fix) load with zero
        // rejected rows and no ruleId token leaks into dish/cuisine values.
        java.nio.file.Path cuisine = java.nio.file.Path.of("..", "data", "cuisine_mapping.txt");
        java.nio.file.Path keywords = java.nio.file.Path.of("..", "data", "name_keyword_mapping.txt");
        if (!Files.exists(cuisine)) {
            cuisine = java.nio.file.Path.of("data", "cuisine_mapping.txt");
            keywords = java.nio.file.Path.of("data", "name_keyword_mapping.txt");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(cuisine), "mapping files present");
        RestaurantClassifier c = new RestaurantClassifier(cuisine.toString(), keywords.toString());
        assertEquals(0, c.getMalformedCuisineRows(), "cuisine_mapping.txt: all rows have 7 fields");
        assertEquals(0, c.getMalformedKeywordRows(), "name_keyword_mapping.txt: all rows have 8 fields");
    }

    @Test
    void noRuleIdTokenLeakIntoValues() {
        // The R2 defect: rule IDs (M##, N##, R##) landing in dishTypes or
        // cuisines. Guard: no value in any dimension looks like a rule ID.
        String[] tags = {"indonesian", "asian", "regional", "padang", "minang", "chinese",
                "sichuan", "burger", "noodle", "pasta", "sushi", "tea"};
        for (int t = 0; t < tags.length; t++) {
            Classification cl = classifier.classify(outlet("Test Shop", "restaurant", "", tags[t]));
            assertNoRuleIds(cl.dishTypes, "dishTypes for tag " + tags[t]);
            assertNoRuleIds(cl.cuisines, "cuisines for tag " + tags[t]);
            // Card labels neither: a leaked rule ID would title-case into the card.
            String[] labels = com.foodnotfound.pipeline.CardLabelBuilder.build(cl);
            assertNoRuleIds(labels, "cardLabels for tag " + tags[t]);
        }
        // And for name-keyword-only outlets (N## rules).
        String[] names = {"Sushi Place", "Nasi Kandar JMT", "Kopitiam Lama", "Tom Yam Sedap", "Ali Bakery"};
        for (int n = 0; n < names.length; n++) {
            Classification cl = classifier.classify(outlet(names[n], "restaurant", "", ""));
            assertNoRuleIds(cl.dishTypes, "dishTypes for name " + names[n]);
            assertNoRuleIds(cl.cuisines, "cuisines for name " + names[n]);
            assertNoRuleIds(com.foodnotfound.pipeline.CardLabelBuilder.build(cl), "cardLabels for " + names[n]);
        }
    }

    /** No value in the array matches the M##/N##/R## ruleId pattern. */
    private static void assertNoRuleIds(String[] values, String where) {
        for (int i = 0; i < values.length; i++) {
            String v = values[i] == null ? "" : values[i];
            assertFalse(v.matches("[MNR]\\d{2}.*"),
                    "ruleId token leaked into " + where + ": [" + v + "]");
        }
    }
}
