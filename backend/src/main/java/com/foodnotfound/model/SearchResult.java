package com.foodnotfound.model;

/**
 * V1 search response (plan Section 19): one page of exact matches plus the
 * honest coverage flags. V1 has no partial matches, relaxation or rating
 * coverage, so those are absent or constant.
 */
public class SearchResult {

    private int exactCount;             // total matching outlets (all pages)
    private int closeCount;             // 0 in V1 (no relaxation)
    private int alternativeCount;       // 0 in V1
    private String message;             // null when there are results
    private RestaurantMatch[] results = new RestaurantMatch[0];
    private int page;
    private int pageSize;
    private int pageCount;
    private String attribution = "Restaurant data © OpenStreetMap contributors, ODbL";
    private SearchCriteria originalCriteria;
    private RestaurantMatch[] unconfirmedAlternatives = new RestaurantMatch[0];
    private RestaurantMatch[] closeMatches = new RestaurantMatch[0];
    private RestaurantMatch[] alternatives = new RestaurantMatch[0];
    private boolean ratingCoverageComplete = true;

    public SearchResult() {
    }

    /** Copy constructor (WIX1002 topic). */
    public SearchResult(SearchResult other) {
        this.exactCount = other.exactCount;
        this.closeCount = other.closeCount;
        this.alternativeCount = other.alternativeCount;
        this.message = other.message;
        this.results = new RestaurantMatch[other.results.length];
        for (int i = 0; i < other.results.length; i++) {
            this.results[i] = new RestaurantMatch(other.results[i]);
        }
        this.page = other.page;
        this.pageSize = other.pageSize;
        this.pageCount = other.pageCount;
        this.attribution = other.attribution;
        this.originalCriteria = other.originalCriteria == null ? null : new SearchCriteria(other.originalCriteria);
        this.unconfirmedAlternatives = new RestaurantMatch[other.unconfirmedAlternatives.length];
        for (int i = 0; i < this.unconfirmedAlternatives.length; i++) {
            this.unconfirmedAlternatives[i] = new RestaurantMatch(other.unconfirmedAlternatives[i]);
        }
        this.ratingCoverageComplete = other.ratingCoverageComplete;
        this.closeMatches = copyMatches(other.closeMatches);
        this.alternatives = copyMatches(other.alternatives);
    }

    private static RestaurantMatch[] copyMatches(RestaurantMatch[] source) {
        RestaurantMatch[] copy = new RestaurantMatch[source.length];
        for (int i = 0; i < source.length; i++) copy[i] = new RestaurantMatch(source[i]);
        return copy;
    }

    public int getExactCount() { return exactCount; }
    public void setExactCount(int v) { this.exactCount = v; }
    public int getCloseCount() { return closeCount; }
    public void setCloseCount(int v) { this.closeCount = v; }
    public int getAlternativeCount() { return alternativeCount; }
    public void setAlternativeCount(int v) { this.alternativeCount = v; }
    public String getMessage() { return message; }
    public void setMessage(String v) { this.message = v; }
    public RestaurantMatch[] getResults() { return results; }
    public void setResults(RestaurantMatch[] v) { this.results = v == null ? new RestaurantMatch[0] : v; }
    public int getPage() { return page; }
    public void setPage(int v) { this.page = v; }
    public int getPageSize() { return pageSize; }
    public void setPageSize(int v) { this.pageSize = v; }
    public int getPageCount() { return pageCount; }
    public void setPageCount(int v) { this.pageCount = v; }
    public String getAttribution() { return attribution; }
    public void setAttribution(String v) { this.attribution = v; }
    public SearchCriteria getOriginalCriteria() { return originalCriteria; }
    public void setOriginalCriteria(SearchCriteria v) {
        this.originalCriteria = v == null ? null : new SearchCriteria(v);
    }
    public RestaurantMatch[] getUnconfirmedAlternatives() { return unconfirmedAlternatives; }
    public void setUnconfirmedAlternatives(RestaurantMatch[] v) {
        this.unconfirmedAlternatives = v == null ? new RestaurantMatch[0] : v;
    }
    public RestaurantMatch[] getCloseMatches() { return closeMatches; }
    public void setCloseMatches(RestaurantMatch[] v) { closeMatches = v == null ? new RestaurantMatch[0] : v; }
    public RestaurantMatch[] getAlternatives() { return alternatives; }
    public void setAlternatives(RestaurantMatch[] v) { alternatives = v == null ? new RestaurantMatch[0] : v; }
    public boolean isRatingCoverageComplete() { return ratingCoverageComplete; }
    public void setRatingCoverageComplete(boolean v) { this.ratingCoverageComplete = v; }
}
