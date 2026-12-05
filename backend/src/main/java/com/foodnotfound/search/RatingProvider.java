package com.foodnotfound.search;

/** Member 3 rating boundary, keeping internal and external sources distinct. */
public abstract class RatingProvider {
    /** Returns a rating only when its named source has evidence for this ID. */
    public abstract RatingInfo getRating(String restaurantId, String source);

    /** One provider's rating with its availability flag and provenance. */
    public static class RatingInfo {
        public final boolean available;
        public final double value;
        public final String source;
        public final String retrievedAt;
        public RatingInfo(boolean available, double value, String source, String retrievedAt) {
            this.available = available;
            this.value = value;
            this.source = source;
            this.retrievedAt = retrievedAt;
        }
    }
}
