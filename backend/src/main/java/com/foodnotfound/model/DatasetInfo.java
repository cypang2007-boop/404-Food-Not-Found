package com.foodnotfound.model;

/**
 * /api/dataset/info response: dataset status, counts, evidence coverage and
 * attribution (plan Section 19; parallel arrays only, master rule 2).
 *
 * Phase 4 Fix 1: ungraded* counters report expected R3 work (values present,
 * evidence entirely empty); evidenceMisalignedRows reports real corruption
 * (non-empty evidence with a mismatched length) and is expected 0.
 */
public class DatasetInfo {

    private String schema;
    private int rowCount;
    private int skippedCount;
    private String[] skipReasons = new String[0];
    private int ungradedEvidenceRows;
    private int ungradedCategoryRows;
    private int ungradedCuisineRows;
    private int ungradedDishRows;
    private int ungradedMealRows;
    private int evidenceMisalignedRows;
    private int dishEvidenceRows;
    private int mealEvidenceRows;
    // Enrichment coverage counts (all 0 while the files are header-only).
    private int enrichmentPriceItems;
    private int enrichmentPriceProfiles;
    private int enrichmentHalalRows;
    private int enrichmentMenuAssets;
    private int enrichmentStorefrontPhotos;
    private int enrichmentContacts;
    private int enrichmentSocialRows;
    private int enrichmentDeliveryRows;
    private int enrichmentMenuRanges;
    private com.foodnotfound.io.EnrichmentFileManager.EnrichmentStats enrichmentLoadReport;

    /** Per-file validation counts and the evidence rows requiring review. */
    public com.foodnotfound.io.EnrichmentFileManager.EnrichmentStats getEnrichmentLoadReport() {
        return enrichmentLoadReport;
    }

    /** Attach the read-only report for the currently loaded dataset. */
    public void setEnrichmentLoadReport(com.foodnotfound.io.EnrichmentFileManager.EnrichmentStats report) {
        this.enrichmentLoadReport = report;
    }

    private int enrichmentOrphans;
    private int enrichmentPriceConflicts;
    private String attribution;
    private String geometryStatus;

    public DatasetInfo() {
    }

    public String getSchema() { return schema; }
    public void setSchema(String v) { this.schema = v; }
    public int getRowCount() { return rowCount; }
    public void setRowCount(int v) { this.rowCount = v; }
    public int getSkippedCount() { return skippedCount; }
    public void setSkippedCount(int v) { this.skippedCount = v; }
    public String[] getSkipReasons() { return skipReasons; }
    public void setSkipReasons(String[] v) { this.skipReasons = v == null ? new String[0] : v; }
    public int getUngradedEvidenceRows() { return ungradedEvidenceRows; }
    public void setUngradedEvidenceRows(int v) { this.ungradedEvidenceRows = v; }
    public int getUngradedCategoryRows() { return ungradedCategoryRows; }
    public void setUngradedCategoryRows(int v) { this.ungradedCategoryRows = v; }
    public int getUngradedCuisineRows() { return ungradedCuisineRows; }
    public void setUngradedCuisineRows(int v) { this.ungradedCuisineRows = v; }
    public int getUngradedDishRows() { return ungradedDishRows; }
    public void setUngradedDishRows(int v) { this.ungradedDishRows = v; }
    public int getUngradedMealRows() { return ungradedMealRows; }
    public void setUngradedMealRows(int v) { this.ungradedMealRows = v; }
    public int getEvidenceMisalignedRows() { return evidenceMisalignedRows; }
    public void setEvidenceMisalignedRows(int v) { this.evidenceMisalignedRows = v; }
    public int getDishEvidenceRows() { return dishEvidenceRows; }
    public void setDishEvidenceRows(int v) { this.dishEvidenceRows = v; }
    public int getMealEvidenceRows() { return mealEvidenceRows; }
    public void setMealEvidenceRows(int v) { this.mealEvidenceRows = v; }
    public int getEnrichmentPriceItems() { return enrichmentPriceItems; }
    public void setEnrichmentPriceItems(int v) { this.enrichmentPriceItems = v; }
    public int getEnrichmentPriceProfiles() { return enrichmentPriceProfiles; }
    public void setEnrichmentPriceProfiles(int v) { this.enrichmentPriceProfiles = v; }
    public int getEnrichmentHalalRows() { return enrichmentHalalRows; }
    public void setEnrichmentHalalRows(int v) { this.enrichmentHalalRows = v; }
    public int getEnrichmentMenuAssets() { return enrichmentMenuAssets; }
    public void setEnrichmentMenuAssets(int v) { this.enrichmentMenuAssets = v; }
    public int getEnrichmentStorefrontPhotos() { return enrichmentStorefrontPhotos; }
    public void setEnrichmentStorefrontPhotos(int v) { this.enrichmentStorefrontPhotos = v; }
    public int getEnrichmentSocialRows() { return enrichmentSocialRows; }
    public void setEnrichmentSocialRows(int v) { enrichmentSocialRows = v; }
    public int getEnrichmentDeliveryRows() { return enrichmentDeliveryRows; }
    public void setEnrichmentDeliveryRows(int v) { enrichmentDeliveryRows = v; }
    public int getEnrichmentContacts() { return enrichmentContacts; }
    public void setEnrichmentContacts(int v) { this.enrichmentContacts = v; }
    public int getEnrichmentMenuRanges() { return enrichmentMenuRanges; }
    public void setEnrichmentMenuRanges(int v) { this.enrichmentMenuRanges = v; }
    public int getEnrichmentOrphans() { return enrichmentOrphans; }
    public void setEnrichmentOrphans(int v) { this.enrichmentOrphans = v; }
    public int getEnrichmentPriceConflicts() { return enrichmentPriceConflicts; }
    public void setEnrichmentPriceConflicts(int v) { this.enrichmentPriceConflicts = v; }
    public String getAttribution() { return attribution; }
    public void setAttribution(String v) { this.attribution = v; }
    public String getGeometryStatus() { return geometryStatus; }
    public void setGeometryStatus(String v) { this.geometryStatus = v; }

    private int clusterCount;
    public int getClusterCount() { return clusterCount; }
    public void setClusterCount(int value) { clusterCount = value; }
    private int clusterAssignedCount;
    public int getClusterAssignedCount() { return clusterAssignedCount; }
    public void setClusterAssignedCount(int value) { clusterAssignedCount = value; }
    private String clusterDatasetVersion = "";
    public String getClusterDatasetVersion() { return clusterDatasetVersion; }
    public void setClusterDatasetVersion(String value) { clusterDatasetVersion = value; }
}
