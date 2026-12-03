package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Evaluates an assigned destination zone while preserving Z99 as unknown. */
public class ZoneFilter extends RestaurantFilter {
    private final String wanted;
    public ZoneFilter(String wanted) { this.wanted = wanted; }
    @Override public String getName() { return "zoneId"; }
    @Override public boolean isHard(SearchContext context) { return false; }
    @Override public RestaurantFilter relaxedCopy() { return new ZoneFilter(""); }
    @Override public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        if (wanted.isEmpty()) return MatchStatus.MATCH;
        if ("Z99".equals(restaurant.getZoneId())) return MatchStatus.UNKNOWN;
        return wanted.equals(restaurant.getZoneId()) ? MatchStatus.MATCH : MatchStatus.FAIL;
    }
}
