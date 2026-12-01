package com.foodnotfound.search;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Synthetic outlet outcomes exercise evaluator plumbing while owner methods remain stubs. */
public class BudgetEvaluatorFixtureTest {
    private final BudgetEvaluator evaluator = new BudgetEvaluator(new ReferenceDecisions(), 100, 50, 5, true);

    @Test
    void allTwentyFourOutletsHaveExpectedIndividualOutcomes() throws Exception {
        checkAllOutlets(evaluator);
    }

    /** The same outcomes must hold with the owner's real methods in production wiring. */
    @Test
    void ownerMethodsProduceTheSameOutcomes() throws Exception {
        checkAllOutlets(new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true));
    }

    /** A complete menu whose serving evidence is blank is UNKNOWN, never NO_RECORDED_MATCH. */
    @Test
    void blankServingEvidenceOnCompleteMenuIsUnknown() {
        MenuItem[] items = {new MenuItem("I1","T90025","D1","Dish","","MAIN","","STANDARD_SINGLE","","",
                900,false,"","OUTLET","","TEST","","","2026-12-01","test")};
        PriceProfile profile = new PriceProfile("T90025","COMPLETE_MENU","ABSENT_VERIFIED",0,
                "ABSENT_VERIFIED",0,"","2026-12-01","test","");
        BudgetResult result = new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true)
                .evaluate(items, 1, profile, new EnrichmentFileManager.MenuRange[0], "MAIN_MEAL", 1500, false);
        assertEquals("UNKNOWN", result.budgetMatch);
    }

    private void checkAllOutlets(BudgetEvaluator ev) throws Exception {
        int checked = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getClass().getResourceAsStream("/budget/outcomes.txt"), StandardCharsets.UTF_8))) {
            reader.readLine();
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\\|", -1);
                String id = fields[0];
                String[] descriptions = fields[8].split(";");
                String[] simplePrices = fields[8].split(",");
                boolean rangeOnly = fields[8].startsWith("RANGE:");
                MenuItem[] items = new MenuItem[rangeOnly ? 0 : descriptions.length == 1
                        && !fields[8].contains(":") ? simplePrices.length : descriptions.length];
                EnrichmentFileManager.MenuRange[] ranges = new EnrichmentFileManager.MenuRange[rangeOnly ? 1 : 0];
                if (rangeOnly) {
                    String[] values = fields[8].split(":");
                    ranges[0] = new EnrichmentFileManager.MenuRange();
                    ranges[0].restaurantId = id;
                    ranges[0].priceBasis = "MEAL";
                    ranges[0].minSen = Integer.parseInt(values[1]);
                    ranges[0].maxSen = Integer.parseInt(values[2]);
                } else {
                    for (int i = 0; i < items.length; i++) {
                        String[] description = fields[8].contains(":") ? descriptions[i].split(":")
                                : new String[] {"D" + i,"MAIN","STANDARD_SINGLE",simplePrices[i]};
                        String portion = description[2];
                        items[i] = new MenuItem("I" + i,id,description[0],"Dish " + description[0],"",
                                description[1],"",portion,
                                "UNKNOWN".equals(portion) ? "NONE" : "LABELLED_ON_MENU",
                                "SHARING".equals(portion) ? "4" : "",Integer.parseInt(description[3]),false,
                                "","OUTLET","","TEST","","","2026-12-01","test");
                    }
                }
                PriceProfile profile = new PriceProfile(id, fields[1], fields[4], Integer.parseInt(fields[5]),
                        fields[6], Integer.parseInt(fields[7]), "", "2026-12-01", "test", "");
                int[] listed = new int[items.length];
                for (int i = 0; i < items.length; i++) listed[i] = items[i].getPriceSen();
                String[] listedBands = com.foodnotfound.service.PriceBandClassifier.rangeFromItems(items, items.length);
                int rangeMin = rangeOnly ? ranges[0].minSen : 0;
                int rangeMax = rangeOnly ? ranges[0].maxSen : 0;
                BudgetResult result = ev.evaluate(items, items.length, profile, ranges,
                        fields[2], Integer.parseInt(fields[3]), false);
                assertEquals(fields[9], result.budgetMatch, id);
                assertEquals(Integer.parseInt(fields[10]), result.eligibleCount, id);
                assertEquals(Integer.parseInt(fields[11]), result.affordableCount, id);
                for (int i = 0; i < items.length; i++) assertEquals(listed[i], items[i].getPriceSen(), id);
                assertArrayEquals(listedBands,
                        com.foodnotfound.service.PriceBandClassifier.rangeFromItems(items, items.length), id);
                if (rangeOnly) {
                    assertEquals(rangeMin, ranges[0].minSen);
                    assertEquals(rangeMax, ranges[0].maxSen);
                }
                checked++;
            }
        }
        assertEquals(27, checked);
    }

    @Test
    void rangeOnlyBudgetUsesPayableEndpointsWithoutCreatingItemEvidence() {
        PriceProfile profile = rangeProfile("EXCLUDED", 10, "ABSENT_VERIFIED", 0);
        BudgetResult below = evaluateRange(profile, 1000);
        assertEquals(RangeStatus.OVER_BUDGET, below.rangeStatus);
        assertEquals("NO_RECORDED_MATCH", below.budgetMatch);
        BudgetResult middle = evaluateRange(profile, 1400);
        assertEquals(RangeStatus.SOME_AFFORDABLE, middle.rangeStatus);
        assertEquals("AFFORDABLE_OPTION_FOUND", middle.budgetMatch);
        BudgetResult top = evaluateRange(profile, 1540);
        assertEquals(RangeStatus.FULL_RANGE, top.rangeStatus);
        assertEquals("AFFORDABLE_OPTION_FOUND", top.budgetMatch); // never an item-level FULL_MATCH
        assertEquals("CONFIRMED", top.budgetCertainty); // existing charge-mode certainty, not meal evidence
    }

    @Test
    void rangeOnlyPartialAndUnknownChargesPreserveExistingCertaintyAndCounts() {
        BudgetResult service = evaluateRange(rangeProfile("EXCLUDED", 10, "UNKNOWN", 0), 1050);
        BudgetResult tax = evaluateRange(rangeProfile("UNKNOWN", 0, "EXCLUDED", 6), 1050);
        assertEquals(RangeStatus.OVER_BUDGET, service.rangeStatus);
        assertEquals(RangeStatus.OVER_BUDGET, tax.rangeStatus);
        for (BudgetResult result : new BudgetResult[] {service, tax,
                evaluateRange(rangeProfile("UNKNOWN", 0, "UNKNOWN", 0), 1400), evaluateRange(null, 1400)}) {
            assertEquals("CHARGES_NOT_CONFIRMED", result.budgetCertainty);
            assertEquals(1, result.budgetExplanation.split("Additional charges not confirmed", -1).length - 1);
        }
        assertEquals(RangeStatus.FULL_RANGE, evaluateRange(null, 1400).rangeStatus);
    }

    @Test
    void rangeWithBothExcludedChargesUsesListedBasisAndInclusivePayableBoundary() {
        PriceProfile profile = rangeProfile("EXCLUDED", 10, "EXCLUDED", 6);
        assertEquals(RangeStatus.OVER_BUDGET, evaluateRange(profile, 1159).rangeStatus);
        assertEquals(RangeStatus.SOME_AFFORDABLE, evaluateRange(profile, 1160).rangeStatus);
    }

    /** Range fixture retains its original listed endpoints, evidence and zero item counts. */
    private BudgetResult evaluateRange(PriceProfile profile, int budgetSen) {
        EnrichmentFileManager.MenuRange range = new EnrichmentFileManager.MenuRange();
        range.restaurantId = "T90030";
        range.priceBasis = "MEAL";
        range.minSen = 1000;
        range.maxSen = 1400;
        BudgetResult result = new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true)
                .evaluate(new MenuItem[0], 0, profile, new EnrichmentFileManager.MenuRange[] {range},
                        "MAIN_MEAL", budgetSen, false);
        assertEquals("RANGE_ONLY", result.budgetEvidence);
        assertEquals(0, result.affordableCount);
        assertEquals(0, result.eligibleCount);
        assertEquals(0, result.excludedCount);
        assertNull(result.affordabilityPercent);
        assertEquals(1000, range.minSen);
        assertEquals(1400, range.maxSen);
        return result;
    }

    private static PriceProfile rangeProfile(String service, int servicePct, String tax, int taxPct) {
        return new PriceProfile("T90030", "RANGE_ONLY", service, servicePct, tax, taxPct, "", "", "", "");
    }

    /** Test-scope implementation mirrors the owner's published decision table only. */
    public static class ReferenceDecisions implements BudgetEvaluator.Decisions {
        public int select(MenuItem[] variants, int count) {
            int best = -1;
            for (int i = 0; i < count; i++) {
                MenuItem item = variants[i];
                if (!MenuItem.PORTION_STANDARD.equals(item.getPortionClass()) || item.isPromo()
                        || MenuItem.EVIDENCE_NONE.equals(item.getPortionEvidence())
                        || (!item.getServesPeople().isEmpty() && !"1".equals(item.getServesPeople()))) continue;
                if (best < 0 || item.getPriceSen() < variants[best].getPriceSen()) best = i;
            }
            return best;
        }
        public RangeStatus classify(int min, int max, int budget) {
            if (min < 0) return RangeStatus.UNKNOWN;
            if (max <= budget) return RangeStatus.FULL_RANGE;
            return min <= budget ? RangeStatus.SOME_AFFORDABLE : RangeStatus.OVER_BUDGET;
        }
        public BudgetTier tier(int affordable, int total, int full, int strong) {
            if (total == 0) return BudgetTier.UNKNOWN;
            if (affordable == 0) return BudgetTier.NO_RECORDED_MATCH;
            if ((long) affordable * 100 >= (long) total * full) return BudgetTier.FULL_MATCH;
            if ((long) affordable * 100 >= (long) total * strong) return BudgetTier.STRONG_MATCH;
            return BudgetTier.LIMITED_MATCH;
        }
    }
}
