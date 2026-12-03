package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Evaluates permanent browsing IDs against their aligned evidence. */
public class CategoryFilter extends RestaurantFilter {
    private final String[] wanted;
    public CategoryFilter(String[] wanted) { this.wanted = wanted; }
    @Override public String getName() { return "categoryIds"; }
    @Override public boolean isHard(SearchContext context) { return false; }
    @Override public RestaurantFilter relaxedCopy() { return null; }
    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        String[] values = restaurant.getCategoryIds();
        String[] evidence = restaurant.getCategoryEvidence();
        boolean supported = false;
        for (int i = 0; i < values.length; i++) {
            String status = CatalogRestaurant.evidenceAt(values, evidence, i);
            if (!"VERIFIED".equals(status) && !"OSM_TAG_SUPPORTED".equals(status)) continue;
            supported = true;
            for (int j = 0; j < wanted.length; j++) {
                if ("ALL".equals(wanted[j]) || values[i].equalsIgnoreCase(wanted[j]))
                    return MatchStatus.MATCH;
            }
        }
        return supported ? MatchStatus.FAIL : MatchStatus.UNKNOWN;
    }
}
