package com.foodnotfound.search;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
                BudgetResult result = ev.evaluate(items, items.length, profile, ranges,
                        fields[2], Integer.parseInt(fields[3]), false);
                assertEquals(fields[9], result.budgetMatch, id);
                assertEquals(Integer.parseInt(fields[10]), result.eligibleCount, id);
                assertEquals(Integer.parseInt(fields[11]), result.affordableCount, id);
                checked++;
            }
        }
        assertEquals(27, checked);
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
