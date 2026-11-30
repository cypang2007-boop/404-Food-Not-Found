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
    public String getAttribution() { return attribution; }
    public void setAttribution(String v) { this.attribution = v; }
    public String getGeometryStatus() { return geometryStatus; }
    public void setGeometryStatus(String v) { this.geometryStatus = v; }
}
