package com.foodnotfound.search;

/** Safe default until Member 3 supplies an agreed rating interface. */
public class NoRatingProvider extends RatingProvider {
    @Override
    public RatingInfo getRating(String restaurantId, String source) {
        return new RatingInfo(false, 0, source, "");
    }
}
