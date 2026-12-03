package com.foodnotfound;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.EnrichmentSummary.PriceBlock;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.PriceBandClassifier;
import com.foodnotfound.service.PriceCalculator;
import com.foodnotfound.search.BudgetEvaluator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** A test-only overlay for a single owner-staged outlet. */
@EnabledIfSystemProperty(named = "staging.dir", matches = ".+")
class StagingCompatibilityTest {
    @TempDir Path temporary;

    /**
     * Precondition: staging.dir points to an isolated staging export with its approval expectations.
     * Postcondition: the real loader and price block agree with the approved rows and profile.
     */
    @Test
    void stagedOutletLoadsThroughProductionPricing() throws Exception {
        Path staged = Path.of(System.getProperty("staging.dir")).toAbsolutePath();
        ObjectMapper mapper = new ObjectMapper();
        JsonNode expected = mapper.readTree(staged.resolve("compatibility.json").toFile());
        String rid = expected.required("restaurantId").asText();
        assertTrue(rid.matches("[RT]\\d{5}"));
        Path original = Path.of("../data").toAbsolutePath().normalize();
        Path copy = temporary.resolve("dataset");
        try (var paths = Files.walk(original)) {
            for (Path path : paths.toList()) {
                Path target = copy.resolve(original.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(target);
                else Files.copy(path, target);
            }
        }
        overlay(copy, staged, "price_items.txt", rid, 1);
        overlay(copy, staged, "price_profile.txt", rid, 0);
        var loaded = new EnrichmentFileManager().loadAll(copy.toString(), temporary.toString(), new String[]{rid}, 1);
        EnrichmentService service = new EnrichmentService(null);
        ReflectionTestUtils.setField(service, "data", loaded);
        PriceBlock price = service.enrichmentFor(rid).getPrice();

        Map<String, MenuItem> actual = new HashMap<>();
        for (int index = 0; index < loaded.itemCount; index++) {
            MenuItem item = loaded.items[index];
            if (rid.equals(item.getRestaurantId())) {
                assertNull(actual.put(item.getItemId(), item));
            }
        }
        JsonNode approved = expected.required("approved");
        assertEquals(approved.size(), actual.size());
        int min = Integer.MAX_VALUE;
        int max = 0;
        for (JsonNode row : approved) {
            String id = row.required("itemId").asText();
            MenuItem item = actual.get(id);
            assertNotNull(item, id);
            int listed = Integer.parseInt(row.required("priceSen").asText());
            assertEquals(listed, item.getPriceSen(), id);
            boolean eligible = priceEligible(row);
            assertEquals(eligible, item.isEligibleForBands(), id);
            if (eligible) {
                min = Math.min(min, listed);
                max = Math.max(max, listed);
            }
        }
        for (JsonNode absent : expected.required("absent")) assertFalse(actual.containsKey(absent.asText()));
        if (max == 0) min = 0;
        assertArrayEquals(PriceBandClassifier.bandsForRange(min, max), price.bands);
        assertEquals(max == 0 ? null : min / 100.0, price.minRM);
        assertEquals(max == 0 ? null : max / 100.0, price.maxRM);
        checkProfile(expected.required("profile"), price, min, max);
        if (rid.equals("R01148")) {
            assertEquals("EXCLUDED", price.serviceChargeMode);
            assertEquals(10, price.serviceChargePct);
            assertEquals("UNKNOWN", price.taxMode);
            assertEquals("PARTIAL", price.chargeCertainty);
            assertTrue(price.finalBillMayBeHigher);
            assertEquals("10% service charge added to listed price; Tax not confirmed; final bill may be higher",
                    price.chargeNote);
        }
        System.out.println(mapper.writeValueAsString(price));
        if (expected.path("dryRun").asBoolean()) System.out.println("DRY RUN — proposed portions; no owner approval");
        MenuItem[] outletItems = actual.values().stream().sorted(java.util.Comparator.comparing(MenuItem::getItemId))
                .toArray(MenuItem[]::new);
        long eligibleMains = java.util.Arrays.stream(outletItems).filter(MenuItem::isEligibleForBands).count();
        System.out.println("Eligible MAIN rows: " + eligibleMains);
        var profile = java.util.Arrays.stream(loaded.profiles, 0, loaded.profileCount)
                .filter(value -> rid.equals(value.getRestaurantId())).findFirst().orElseThrow();
        var evaluator = new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true);
        for (int budget : new int[]{40, 60, 100, 200}) {
            var result = evaluator.evaluate(outletItems, outletItems.length, profile,
                    new EnrichmentFileManager.MenuRange[0], "MAIN_MEAL", budget * 100, false);
            System.out.println("Budget RM" + budget + " " + mapper.writeValueAsString(result));
        }
    }

    private static boolean priceEligible(JsonNode row) {
        String portion = row.required("portionClass").asText();
        String evidence = row.required("portionEvidence").asText();
        String promo = row.required("isPromo").asText();
        String serves = row.required("servesPeople").asText();
        return "MAIN".equals(row.required("mealType").asText()) && "STANDARD_SINGLE".equals(portion)
                && List.of("LABELLED_ON_MENU", "STAFF_CONFIRMED", "SEEN_IN_PHOTO", "CONVENTIONAL_SINGLE_SERVE").contains(evidence)
                && !("Y".equalsIgnoreCase(promo) || "true".equalsIgnoreCase(promo))
                && (serves.isEmpty() || "1".equals(serves));
    }

    private static void checkProfile(JsonNode profile, PriceBlock price, int min, int max) {
        String serviceMode = profile.required("serviceChargeMode").asText();
        String taxMode = profile.required("taxMode").asText();
        assertEquals(profile.required("priceCompleteness").asText(), price.completeness);
        assertEquals(serviceMode, price.serviceChargeMode);
        assertEquals(taxMode, price.taxMode);
        Integer servicePct = "EXCLUDED".equals(serviceMode) ? profile.required("serviceChargePct").asInt() : null;
        Integer taxPct = "EXCLUDED".equals(taxMode) ? profile.required("taxPct").asInt() : null;
        assertEquals(servicePct, price.serviceChargePct);
        assertEquals(taxPct, price.taxPct);
        int known = ("UNKNOWN".equals(serviceMode) ? 0 : 1) + ("UNKNOWN".equals(taxMode) ? 0 : 1);
        assertEquals(known == 2 ? "FULLY_KNOWN" : known == 1 ? "PARTIAL" : "UNKNOWN", price.chargeCertainty);
        assertEquals(known < 2, price.finalBillMayBeHigher);
        if (known == 0 || max == 0) {
            assertNull(price.payableMinRM);
            assertNull(price.payableMaxRM);
        } else {
            int serviceRate = servicePct == null ? 0 : servicePct;
            int taxRate = taxPct == null ? 0 : taxPct;
            assertEquals(PriceCalculator.payableSen(min, serviceMode, serviceRate, taxMode, taxRate) / 100.0, price.payableMinRM);
            assertEquals(PriceCalculator.payableSen(max, serviceMode, serviceRate, taxMode, taxRate) / 100.0, price.payableMaxRM);
        }
    }

    private static void overlay(Path copy, Path staged, String file, String rid, int idColumn) throws Exception {
        Path target = copy.resolve(file);
        List<String> lines = Files.readAllLines(target);
        List<String> replacement = Files.readAllLines(staged.resolve(file));
        assertEquals(lines.get(1), replacement.get(1), file);
        List<String> merged = new ArrayList<>(lines.subList(0, 2));
        for (String line : lines.subList(2, lines.size())) {
            if (!line.isBlank() && !line.startsWith("#") && !rid.equals(line.split("\\|", -1)[idColumn])) merged.add(line);
        }
        for (String line : replacement.subList(2, replacement.size())) {
            if (line.isBlank()) continue;
            assertEquals(rid, line.split("\\|", -1)[idColumn]);
            merged.add(line);
        }
        Files.write(target, merged);
    }
}
