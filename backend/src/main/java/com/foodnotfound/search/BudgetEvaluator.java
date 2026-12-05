package com.foodnotfound.search;

import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import com.foodnotfound.service.PriceCalculator;

/** Evaluates recorded individual dishes with the owner's three decision methods. */
public class BudgetEvaluator {
    /** Allows fixture tests to exercise orchestration while owner methods are stubs. */
    public interface Decisions {
        int select(MenuItem[] variants, int count);
        RangeStatus classify(int minSen, int maxSen, int budgetSen);
        BudgetTier tier(int affordable, int total, int fullPct, int strongPct);
    }

    /** Production adapter delegates every decision to the reserved owner method. */
    public static class OwnerDecisions implements Decisions {
        public int select(MenuItem[] variants, int count) {
            return MealPortionSelector.selectSuitablePortion(variants, count);
        }
        public RangeStatus classify(int minSen, int maxSen, int budgetSen) {
            return BudgetCompatibility.classifyRange(minSen, maxSen, budgetSen);
        }
        public BudgetTier tier(int affordable, int total, int fullPct, int strongPct) {
            return BudgetCompatibility.tierFor(affordable, total, fullPct, strongPct);
        }
    }

    private final Decisions decisions;
    private final int fullPct;
    private final int strongPct;
    private final int partialMinItems;
    private final boolean itemLevelEnabled;

    /** Precondition: percentage thresholds and minimum count are configured. */
    public BudgetEvaluator(Decisions decisions, int fullPct, int strongPct, int partialMinItems,
                           boolean itemLevelEnabled) {
        this.decisions = decisions;
        this.fullPct = fullPct;
        this.strongPct = strongPct;
        this.partialMinItems = partialMinItems;
        this.itemLevelEnabled = itemLevelEnabled;
    }

    /** The owner stubs make budget requests fail clearly until integration. */
    public void ensureAvailable(int budgetSen) {
        decisions.classify(BudgetCompatibility.NO_PRICE, BudgetCompatibility.NO_PRICE, budgetSen);
    }

    /** Count recorded payable prices at or below a positive budget. */
    public static int countAffordable(int[] payableSen, int count, int budgetSen) {
        if (payableSen == null || count < 0 || count > payableSen.length || budgetSen <= 0)
            throw new com.foodnotfound.exception.InvalidBudgetInputException("Invalid payable prices or budget");
        int affordable = 0;
        for (int i = 0; i < count; i++) {
            if (payableSen[i] <= budgetSen) affordable++;
        }
        return affordable;
    }

    /**
     * Evaluate one outlet's accepted evidence for one intent and budget.
     * Precondition: budgetSen > 0 and arrays contain only the outlet's rows.
     * Postcondition: returns counts, certainty and an honest evidence label.
     */
    public BudgetResult evaluate(MenuItem[] items, int count, PriceProfile profile,
                                 EnrichmentFileManager.MenuRange[] ranges, String intent, int budgetSen,
                                 boolean priceConflict) {
        BudgetResult result = new BudgetResult();
        if (priceConflict) {
            result.budgetExplanation = "Conflicting prices need review";
            return result;
        }
        if (profile != null) {
            result.budgetEvidence = profile.getPriceCompleteness();
            result.budgetCertainty = profile.chargesConfirmed() ? "CONFIRMED" : "CHARGES_NOT_CONFIRMED";
        }
        if (!itemLevelEnabled || count == 0) return evaluateRange(result, ranges, profile, intent, budgetSen);

        MenuItem[] intentRows = new MenuItem[count];
        int intentCount = 0;
        boolean unknownServing = false;
        for (int i = 0; i < count; i++) {
            MenuItem item = items[i];
            if (!inIntent(item.getMealType(), intent)) continue;
            intentRows[intentCount++] = item;
            unknownServing |= MenuItem.PORTION_UNKNOWN.equals(item.getPortionClass())
                    || !hasRecordedEvidence(item.getPortionEvidence());
        }
        String[] dishIds = new String[intentCount];
        int dishCount = 0;
        int[] selectedPrices = new int[intentCount];
        String[] reasons = new String[intentCount];
        for (int i = 0; i < intentCount; i++) {
            String dish = intentRows[i].getDishId();
            boolean seen = false;
            for (int j = 0; j < dishCount; j++) if (dish.equals(dishIds[j])) seen = true;
            if (seen) continue;
            dishIds[dishCount++] = dish;
            MenuItem[] variants = new MenuItem[intentCount];
            int variantsCount = 0;
            for (int j = 0; j < intentCount; j++)
                if (dish.equals(intentRows[j].getDishId())) variants[variantsCount++] = intentRows[j];
            int selected = decisions.select(variants, variantsCount);
            if (selected < 0) {
                reasons[result.excludedCount++] = MenuItem.PORTION_SHARING.equals(variants[0].getPortionClass())
                        ? "sharing" : "portion not established";
                continue;
            }
            MenuItem item = variants[selected];
            int listedSen = item.getPriceSen();
            selectedPrices[result.eligibleCount++] = profile == null ? listedSen
                    : PriceCalculator.payableSen(listedSen, profile.getServiceChargeMode(),
                    profile.getServiceChargePct(), profile.getTaxMode(), profile.getTaxPct());
        }
        result.excludedReasons = new String[result.excludedCount];
        System.arraycopy(reasons, 0, result.excludedReasons, 0, result.excludedCount);
        if (result.eligibleCount == 0) {
            if (profile != null && PriceProfile.COMPLETENESS_COMPLETE.equals(profile.getPriceCompleteness())
                    && !unknownServing) {
                result.budgetMatch = "NO_RECORDED_MATCH";
                result.budgetExplanation = "No individual " + intent.toLowerCase() + " recorded on the verified menu";
            }
            return result;
        }
        int minimum = Integer.MAX_VALUE, maximum = 0;
        for (int i = 0; i < result.eligibleCount; i++) {
            int price = selectedPrices[i];
            if (price < minimum) minimum = price;
            if (price > maximum) maximum = price;
        }
        result.affordableCount = countAffordable(selectedPrices, result.eligibleCount, budgetSen);
        result.rangeStatus = decisions.classify(minimum, maximum, budgetSen);
        result.affordabilityPercent = 100.0 * result.affordableCount / result.eligibleCount;
        BudgetTier tier = decisions.tier(result.affordableCount, result.eligibleCount, fullPct, strongPct);
        boolean complete = profile != null && PriceProfile.COMPLETENESS_COMPLETE.equals(profile.getPriceCompleteness());
        boolean partialEnough = profile != null && PriceProfile.COMPLETENESS_PARTIAL.equals(profile.getPriceCompleteness())
                && result.eligibleCount >= partialMinItems;
        if (result.affordableCount == 0) result.budgetMatch = "NO_RECORDED_MATCH";
        else if (!complete && !partialEnough) result.budgetMatch = "AFFORDABLE_OPTION_FOUND";
        else if (partialEnough && tier == BudgetTier.FULL_MATCH) result.budgetMatch = "STRONG_MATCH";
        else result.budgetMatch = tier.name();
        result.budgetExplanation = result.affordableCount + " of " + result.eligibleCount
                + " recorded " + intent.toLowerCase() + " dishes within the budget"
                + (complete ? " · complete menu" : " · partial menu");
        if (!"CONFIRMED".equals(result.budgetCertainty))
            result.budgetExplanation += " · Additional charges not confirmed";
        return result;
    }

    private BudgetResult evaluateRange(BudgetResult result, EnrichmentFileManager.MenuRange[] ranges,
                                       PriceProfile profile, String intent, int budgetSen) {
        if (!"MAIN_MEAL".equals(intent)) return result;
        for (int i = 0; i < ranges.length; i++) {
            EnrichmentFileManager.MenuRange range = ranges[i];
            if (!"MEAL".equals(range.priceBasis)) continue;
            result.budgetEvidence = "RANGE_ONLY";
            int minimum = range.minSen, maximum = range.maxSen;
            if (profile != null) {
                minimum = PriceCalculator.payableSen(minimum, profile.getServiceChargeMode(),
                        profile.getServiceChargePct(), profile.getTaxMode(), profile.getTaxPct());
                maximum = PriceCalculator.payableSen(maximum, profile.getServiceChargeMode(),
                        profile.getServiceChargePct(), profile.getTaxMode(), profile.getTaxPct());
            }
            result.rangeStatus = decisions.classify(minimum, maximum, budgetSen);
            result.budgetMatch = result.rangeStatus == RangeStatus.OVER_BUDGET
                    ? "NO_RECORDED_MATCH" : result.rangeStatus == RangeStatus.UNKNOWN
                    ? "UNKNOWN" : "AFFORDABLE_OPTION_FOUND";
            result.budgetExplanation = "Recorded main meal range; individual menu coverage unknown";
            if (!"CONFIRMED".equals(result.budgetCertainty))
                result.budgetExplanation += " · Additional charges not confirmed";
            return result;
        }
        return result;
    }

    /** True only for the four recorded serving-evidence kinds; NONE, blank and other text are not evidence. */
    private static boolean hasRecordedEvidence(String evidence) {
        return MenuItem.EVIDENCE_LABELLED.equals(evidence) || MenuItem.EVIDENCE_STAFF.equals(evidence)
                || MenuItem.EVIDENCE_PHOTO.equals(evidence) || MenuItem.EVIDENCE_CONVENTIONAL.equals(evidence);
    }

    private static boolean inIntent(String mealType, String intent) {
        if (MenuItem.MEAL_SIDE.equals(mealType)) return false;
        return switch (intent) {
            case "MAIN_MEAL" -> MenuItem.MEAL_MAIN.equals(mealType);
            case "LIGHT_MEAL" -> MenuItem.MEAL_MAIN.equals(mealType) || MenuItem.MEAL_LIGHT.equals(mealType);
            case "SNACK" -> MenuItem.MEAL_SNACK.equals(mealType);
            case "DESSERT" -> MenuItem.MEAL_DESSERT.equals(mealType);
            case "DRINK" -> MenuItem.MEAL_DRINK.equals(mealType);
            default -> false;
        };
    }
}
