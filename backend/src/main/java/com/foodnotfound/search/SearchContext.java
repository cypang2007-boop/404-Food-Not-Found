package com.foodnotfound.search;

import com.foodnotfound.service.EnrichmentService;

/** Search dependencies and the per-request rating lookup limit. */
public class SearchContext {
    public static final int MAX_RATING_LOOKUPS = 30;
    private final EnrichmentService enrichment;
    private final RatingProvider ratings;
    private int ratingLookups;
    private boolean ratingCoverageComplete = true;
    private RatingProvider.RatingInfo lastRating;
    private BudgetResult lastBudget;

    public SearchContext(EnrichmentService enrichment, RatingProvider ratings) {
        this.enrichment = enrichment;
        this.ratings = ratings;
    }

    public EnrichmentService getEnrichment() { return enrichment; }
    public RatingProvider getRatings() { return ratings; }
    public int getRatingLookups() { return ratingLookups; }
    public boolean isRatingCoverageComplete() { return ratingCoverageComplete; }
    public RatingProvider.RatingInfo getLastRating() { return lastRating; }
    public void setLastRating(RatingProvider.RatingInfo rating) { lastRating = rating; }
    public BudgetResult getLastBudget() { return lastBudget; }
    public void setLastBudget(BudgetResult budget) { lastBudget = budget; }

    /** Reserve one provider lookup and report when the configured cap is reached. */
    public boolean reserveRatingLookup() {
        if (ratingLookups >= MAX_RATING_LOOKUPS) {
            ratingCoverageComplete = false;
            return false;
        }
        ratingLookups++;
        return true;
    }
}
