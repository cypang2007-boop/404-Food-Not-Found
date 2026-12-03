package com.foodnotfound;

import com.foodnotfound.model.MenuItem;
import com.foodnotfound.search.BudgetEvaluator;
import com.foodnotfound.search.BudgetResult;
import com.foodnotfound.service.EnrichmentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks direct budget results for the unsigned R2 rehearsal datasets. */
@SpringBootTest
@EnabledIfSystemProperty(named = "web.menu.budget.fixture", matches = "true")
class WebMenuBudgetCompatibilityTest {
    @Autowired
    private EnrichmentService enrichment;

    /** Precondition: app.data-dir is the disposable dataset prepared for A or B.
     * Postcondition: the real evaluator preserves serving and charge requirements. */
    @Test
    void evaluatesEveryRequestedBudgetEvenWhenSearchOmitsTheOutlet() {
        boolean proposed = Boolean.getBoolean("web.menu.budget.proposed");
        verifyOutlet("R00222", 78, proposed ? 20 : 0, proposed ? new int[] {0, 0, 0, 2, 20} : new int[5]);
        verifyOutlet("R01871", 48, proposed ? 13 : 0, new int[5]);
    }

    /** Use the production owner decisions and the partial-menu threshold. */
    private void verifyOutlet(String id, int rowCount, int eligible, int[] affordable) {
        MenuItem[] items = enrichment.itemsFor(id);
        assertEquals(rowCount, items.length);
        BudgetEvaluator evaluator = new BudgetEvaluator(new BudgetEvaluator.OwnerDecisions(), 100, 50, 5, true);
        int[] budgets = {10, 15, 20, 25, 50};
        for (int i = 0; i < budgets.length; i++) {
            BudgetResult result = evaluator.evaluate(items, items.length, enrichment.profileFor(id),
                    enrichment.rangeFor(id), "MAIN_MEAL", 100 * budgets[i],
                    enrichment.getStats().hasPriceConflict(id));
            assertEquals(eligible, result.eligibleCount, id);
            assertEquals(affordable[i], result.affordableCount, id);
            assertEquals("CHARGES_NOT_CONFIRMED", result.budgetCertainty, id);
            String expected = eligible == 0 ? "UNKNOWN" : affordable[i] == 0 ? "NO_RECORDED_MATCH"
                    : affordable[i] == eligible ? "STRONG_MATCH" : "LIMITED_MATCH";
            assertEquals(expected, result.budgetMatch, id);
            System.out.printf("WEB_MENU_BUDGET %s RM%d %d/%d %s %s%n",
                    id, budgets[i], result.affordableCount, result.eligibleCount, result.budgetMatch,
                    result.budgetCertainty);
        }
    }
}
