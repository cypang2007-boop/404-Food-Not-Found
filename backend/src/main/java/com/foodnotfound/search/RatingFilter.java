package com.foodnotfound.search;

import com.foodnotfound.model.CatalogRestaurant;

/** Optional rating threshold with a per-search provider lookup cap. */
public class RatingFilter extends RestaurantFilter {
    private final double minimum;
    public RatingFilter(double minimum) { this.minimum = minimum; }
    @Override public String getName() { return "minRating"; }
    @Override public boolean isHard(SearchContext context) { return false; }
    @Override public RestaurantFilter relaxedCopy() {
        return minimum > 0.5 ? new RatingFilter(minimum - 0.5) : null;
    }
    @Override
    public MatchStatus evaluate(CatalogRestaurant restaurant, SearchContext context) {
        if (!context.reserveRatingLookup()) return MatchStatus.UNKNOWN;
        RatingProvider.RatingInfo rating = context.getRatings().getRating(restaurant.getRestaurantId(), "INTERNAL");
        context.setLastRating(rating);
        if (!rating.available) return MatchStatus.UNKNOWN;
        return rating.value >= minimum ? MatchStatus.MATCH : MatchStatus.FAIL;
    }
}
