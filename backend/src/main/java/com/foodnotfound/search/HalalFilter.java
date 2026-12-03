package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** A hard halal criterion resolved from the outlet's evidence rows. */
public class HalalFilter extends RestaurantFilter {
    private final String option;
    public HalalFilter(String option) { this.option = option; }
    @Override public String getName() { return "halalFilter"; }
    @Override public boolean isHard(SearchContext context) { return true; }
    @Override public RestaurantFilter relaxedCopy() { return null; }
    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        if (context.getEnrichment() == null) return MatchStatus.UNKNOWN;
        String status = context.getEnrichment().enrichmentFor(restaurant.getRestaurantId()).getHalal().status;
        if ("UNKNOWN".equals(status)) return MatchStatus.UNKNOWN;
        boolean match = switch (option) {
            case "CERTIFIED_ONLY" -> "HALAL_CERTIFIED".equals(status);
            case "INCLUDE_INDICATED" -> "HALAL_CERTIFIED".equals(status) || "HALAL_INDICATED".equals(status);
            case "NON_HALAL_ONLY" -> "NON_HALAL".equals(status);
            default -> false;
        };
        return match ? MatchStatus.MATCH : MatchStatus.FAIL;
    }
}
