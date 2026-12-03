package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Evaluates cuisine values against their aligned evidence statuses. */
public class CuisineFilter extends RestaurantFilter {
    private final String[] wanted;
    public CuisineFilter(String[] wanted) { this.wanted = wanted; }
    @Override public String getName() { return "cuisines"; }
    @Override public boolean isHard(SearchContext context) { return false; }
    @Override public RestaurantFilter relaxedCopy() { return null; }

    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        String[] values = restaurant.getCuisines();
        String[] evidence = restaurant.getCuisineEvidence();
        boolean supported = false;
        for (int i = 0; i < values.length; i++) {
            String status = CatalogRestaurant.evidenceAt(values, evidence, i);
            if (!"VERIFIED".equals(status) && !"OSM_TAG_SUPPORTED".equals(status)) continue;
            supported = true;
            for (int j = 0; j < wanted.length; j++) {
                if (values[i].equalsIgnoreCase(wanted[j])) return MatchStatus.MATCH;
            }
        }
        return supported ? MatchStatus.FAIL : MatchStatus.UNKNOWN;
    }
}
