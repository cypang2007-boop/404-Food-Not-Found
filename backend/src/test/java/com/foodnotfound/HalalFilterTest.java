package com.foodnotfound;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.CatalogManager;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.RestaurantManager.Match;
import com.foodnotfound.service.RestaurantManager.SearchCriteria;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The halal filter is a hard rule: only places tagged diet:halal=yes/only on OSM, never relaxed, unknown never matches. */
class HalalFilterTest {
    private final RestaurantManager manager = new RestaurantManager();

    @Test
    void bundledDataCarriesTheOsmTags() {
        int halal = 0, notHalal = 0;
        for (Restaurant r : manager.getAll()) {
            if ("HALAL".equals(r.getHalal())) halal++;
            else if ("NOT_HALAL".equals(r.getHalal())) notHalal++;
            else assertNull(r.getHalal(), "only HALAL, NOT_HALAL or unknown (null)");
        }
        assertTrue(halal > 0, "some restaurants are tagged halal");
        assertTrue(notHalal > 0, "some restaurants are tagged not halal");
    }

    @Test
    void unknownDietaryEvidenceFallsBackToBundledOsmTags() {
        var withoutDietaryRows = new EnrichmentService(new CatalogManager());
        var legacy = new RestaurantManager(withoutDietaryRows);
        legacy.afterSingletonsInstantiated();
        int positive = 0, negative = 0;
        for (Restaurant outlet : legacy.getAll()) {
            String fallback = manager.getById(outlet.getId()).getHalal();
            assertEquals(fallback, outlet.getHalal(), outlet.getId());
            assertEquals(fallback == null ? "" : "OSM_TAG", outlet.getHalalBasis(), outlet.getId());
            if ("HALAL".equals(fallback)) positive++;
            if ("NOT_HALAL".equals(fallback)) negative++;
        }
        assertTrue(positive > 0);
        assertTrue(negative > 0);
    }

    @Test
    void halalOnlyReturnsTaggedPlacesAndNeverRelaxesIt() {
        var criteria = new SearchCriteria(null, 10.0, null, null, null, null, 5.0, false, null, true);
        var result = manager.search(criteria);
        for (Match[] group : new Match[][] { result.exactMatches(), result.closeMatches(), result.alternatives() }) {
            for (Match m : group) assertEquals("HALAL", m.restaurant().getHalal(), m.restaurant().getName());
        }
    }

    @Test
    void filterOffKeepsUntaggedPlaces() {
        var all = manager.search(new SearchCriteria(null, 10.0, null, null, null, null, null, false, null, false));
        var halal = manager.search(new SearchCriteria(null, 10.0, null, null, null, null, null, false, null, true));
        assertTrue(halal.exactMatches().length > 0);
        assertTrue(all.exactMatches().length > halal.exactMatches().length);
    }
}
