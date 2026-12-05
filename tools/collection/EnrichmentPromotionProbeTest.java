package com.foodnotfound;

import com.fasterxml.jackson.core.json.JsonWriteFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.foodnotfound.controller.RestaurantController;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.search.BudgetFilter;
import com.foodnotfound.search.MatchStatus;
import com.foodnotfound.search.PriceBandFilter;
import com.foodnotfound.search.SearchContext;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.RestaurantManager;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** Read-only promotion probe compiled only in the disposable rehearsal backend. */
class EnrichmentPromotionProbeTest {
    /** Load the proposed copy and exercise the production controller and filters. */
    @Test
    void inspectSimulatedDataset() throws Exception {
        String data = System.getProperty("app.data-dir");
        String id = System.getProperty("promotion.restaurant");
        RestaurantManager manager = new RestaurantManager();
        manager.setDataDir(data);
        manager.load();
        assertTrue(manager.isDatasetAvailable());
        EnrichmentService enrichment = new EnrichmentService(manager);
        ReflectionTestUtils.setField(enrichment, "dataDir", data);
        ReflectionTestUtils.setField(enrichment, "mediaDir", data);
        enrichment.load();
        manager.setEnrichmentService(enrichment);
        RestaurantController controller = new RestaurantController(manager, enrichment);

        ObjectMapper mapper = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
        var report = mapper.createObjectNode();
        report.put("restaurants", manager.getRestaurantCount());
        report.put("skipped", manager.getLoadStats().skippedRows);
        var items = enrichment.itemsFor(id);
        int eligible = 0;
        for (var item : items) if (item.isEligibleForBands()) eligible++;
        report.put("items", items.length);
        report.put("profiles", enrichment.profileFor(id) == null ? 0 : 1);
        report.put("eligibleMains", eligible);
        report.set("price", mapper.valueToTree(controller.getById(id).getEnrichment().getPrice()));

        var outlet = manager.getById(id);
        report.put("storedBasis", outlet.getPriceBasis());
        report.put("storedMinRM", outlet.getMinPriceRM());
        report.put("storedMaxRM", outlet.getMaxPriceRM());
        SearchCriteria display = new SearchCriteria();
        display.setZoneId(outlet.getZoneId());
        display.setPageSize(50);
        var displayed = find(controller.search(display).getResults(), id);
        report.set("display", mapper.valueToTree(displayed));

        var budgets = report.putArray("budgets");
        for (int amount : new int[] {40, 60, 100, 200}) {
            SearchCriteria criteria = new SearchCriteria();
            criteria.setZoneId(outlet.getZoneId());
            criteria.setStrictBudget(true);
            criteria.setMaxBudgetRM((double) amount);
            criteria.setPageSize(50);
            var result = controller.search(criteria);
            var evidence = budgets.addObject().put("rm", amount);
            var row = find(result.getResults(), id);
            if (row != null) {
                evidence.put("bucket", "results");
            } else {
                row = find(result.getUnconfirmedAlternatives(), id);
                evidence.put("bucket", row != null ? "unconfirmedAlternatives" : "absent");
            }
            if (row != null) {
                evidence.put("affordable", row.getAffordableCount());
                evidence.put("eligible", row.getEligibleCount());
                evidence.put("tier", row.getBudgetMatch());
                evidence.put("certainty", row.getBudgetCertainty());
                evidence.put("isReference", row.isPriceIsReference());
            }
        }

        // The empty context isolates the stored REF rows. The joined context
        // proves a real menu can supply independent evidence to the pilot.
        SearchContext referenceOnly = new SearchContext(new EnrichmentService(null), null);
        SearchContext joined = new SearchContext(enrichment, null);
        PriceBandFilter bands = new PriceBandFilter(new String[] {"P1", "P2", "P3", "P4", "P5"});
        BudgetFilter strict = new BudgetFilter(20000, true);
        int referenceRows = 0;
        int referenceUnknown = 0;
        int otherUnknown = 0;
        for (int i = 0; i < manager.getRestaurantCount(); i++) {
            var row = manager.getByIdAt(i);
            if (!row.isPriceKnown() || !row.getPriceBasis().startsWith("REF_")) continue;
            referenceRows++;
            if (unknown(row, bands, strict, referenceOnly)) referenceUnknown++;
            if (!id.equals(row.getRestaurantId()) && unknown(row, bands, strict, joined)) otherUnknown++;
        }
        report.put("referenceRows", referenceRows);
        report.put("referenceOnlyUnknown", referenceUnknown);
        report.put("otherReferencesUnknownAfterJoin", otherUnknown);
        report.put("pilotJoinedBand", bands.evaluate(outlet, joined).name());
        report.put("pilotJoinedStrictBudget", strict.evaluate(outlet, joined).name());
        System.out.println("ENRICHMENT_PROMOTION_PROOF " + mapper.writeValueAsString(report));
    }

    private static boolean unknown(com.foodnotfound.model.Restaurant row, PriceBandFilter bands,
                                   BudgetFilter strict, SearchContext context) {
        assertArrayEquals(new String[] {"PX"}, row.getPriceBandIds());
        var band = bands.evaluate(row, context);
        context.setLastBudget(null);
        var budget = strict.evaluate(row, context);
        return band == MatchStatus.UNKNOWN && budget == MatchStatus.UNKNOWN
                && context.getLastBudget() != null && "UNKNOWN".equals(context.getLastBudget().budgetMatch);
    }

    private static RestaurantMatch find(RestaurantMatch[] rows, String id) {
        for (var row : rows) if (id.equals(row.getRestaurantId())) return row;
        return null;
    }
}

