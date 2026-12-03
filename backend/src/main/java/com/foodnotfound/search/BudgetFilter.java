package com.foodnotfound.search;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.model.CatalogRestaurant;

/** Guards the unfinished owner methods from reaching a budget result. */
public class BudgetFilter extends RestaurantFilter {
    private final int budgetSen;
    private final boolean strict;
    private final String intent;
    private final BudgetEvaluator evaluator;
    public BudgetFilter(int budgetSen, boolean strict) {
        this(budgetSen, strict, "MAIN_MEAL", new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true));
    }
    public BudgetFilter(int budgetSen, boolean strict, String intent, BudgetEvaluator evaluator) {
        this.budgetSen = budgetSen;
        this.strict = strict;
        this.intent = intent;
        this.evaluator = evaluator;
    }
    @Override public String getName() { return "maxBudgetRM"; }
    @Override public boolean isHard(SearchContext context) { return strict; }
    @Override public RestaurantFilter relaxedCopy() {
        return strict ? null : new BudgetFilter(budgetSen + 500, false, intent, evaluator);
    }
    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        try {
            if (restaurant == null || context == null) {
                evaluator.ensureAvailable(budgetSen);
                return MatchStatus.UNKNOWN;
            }
            var enrichment = context.getEnrichment();
            if (enrichment == null) return MatchStatus.UNKNOWN;
            String id = restaurant.getRestaurantId();
            BudgetResult result = evaluator.evaluate(enrichment.itemsFor(id), enrichment.itemsFor(id).length,
                    enrichment.profileFor(id), enrichment.rangeFor(id), intent, budgetSen,
                    enrichment.getStats().hasPriceConflict(id));
            context.setLastBudget(result);
            if ("UNKNOWN".equals(result.budgetMatch)) return MatchStatus.UNKNOWN;
            if ("NO_RECORDED_MATCH".equals(result.budgetMatch)) return MatchStatus.FAIL;
            return MatchStatus.MATCH;
        } catch (UnsupportedOperationException waitingForOwner) {
            throw new InvalidPreferenceException("FILTER_NOT_AVAILABLE", "maxBudgetRM",
                    "Budget matching is awaiting the owner's three methods");
        }
    }
}
