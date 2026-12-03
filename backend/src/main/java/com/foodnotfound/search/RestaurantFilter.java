package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Shared contract for evidence-aware filters in the search loop. */
public abstract class RestaurantFilter {
    public abstract String getName();
    public abstract boolean isHard(SearchContext context);
    public abstract MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context);
    /** Returns a weaker optional filter, or null for a hard preference. */
    public abstract RestaurantFilter relaxedCopy();
}
