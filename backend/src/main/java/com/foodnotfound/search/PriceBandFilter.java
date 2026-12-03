package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Matches selected meal price bands from independently recorded evidence. */
public class PriceBandFilter extends RestaurantFilter {
    private final String[] wanted;
    public PriceBandFilter(String[] wanted) { this.wanted = wanted; }
    @Override public String getName() { return "priceBands"; }
    @Override public boolean isHard(SearchContext context) { return false; }
    @Override public RestaurantFilter relaxedCopy() { return null; }
    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        String[] available = restaurant.getPriceBandIds();
        if (context.getEnrichment() != null) {
            if (context.getEnrichment().getStats().hasPriceConflict(restaurant.getRestaurantId()))
                return MatchStatus.UNKNOWN;
            String[] enrichmentBands = context.getEnrichment()
                    .enrichmentFor(restaurant.getRestaurantId()).getPrice().bands;
            if (enrichmentBands.length > 0
                    && !(enrichmentBands.length == 1 && "PX".equals(enrichmentBands[0])))
                available = enrichmentBands;
        }
        if (available.length == 0 || (available.length == 1 && "PX".equals(available[0])))
            return MatchStatus.UNKNOWN;
        for (int i = 0; i < wanted.length; i++) {
            for (int j = 0; j < available.length; j++) {
                if (wanted[i].equals(available[j])) return MatchStatus.MATCH;
            }
        }
        return MatchStatus.FAIL;
    }
}
