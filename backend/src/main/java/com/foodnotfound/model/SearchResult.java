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
}
