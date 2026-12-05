package com.foodnotfound.model;

/**
 * One row of data/menu_assets.txt (plan §7 / §13.5): one menu page/image/PDF
 * link with its permission and display mode. Pages of one menu are ordered by
 * pageIndex; pageTotal must match across the set.
 *
 * Display rule: HOSTED_MEDIA only when the file exists inside app.media-dir AND
 * the permission allows hosting; otherwise the loader forces OFFICIAL_LINK.
 */
public class MenuAsset {

    public static final String TYPE_IMAGE = "IMAGE";
    public static final String TYPE_PDF = "PDF";
    public static final String TYPE_LINK = "LINK";

    public static final String PERM_OWNER = "OWNER_PERMISSION";
    public static final String PERM_TEAM = "TEAM_TAKEN_WITH_PERMISSION";
    public static final String PERM_LICENSED = "LICENSED";
    public static final String PERM_LINK_ONLY = "LINK_ONLY";

    public static final String DISPLAY_HOSTED = "HOSTED_MEDIA";
    public static final String DISPLAY_LINK = "OFFICIAL_LINK";

    private String assetId;
    private String restaurantId;
    private String menuVersion;
    private int pageIndex;
    private int pageTotal;
    private String assetType;       // IMAGE / PDF / LINK
    private String path;            // RELATIVE path inside media dir
    private String sourceType;
    private String sourceUrl;
    private String permission;
    private String displayMode;     // HOSTED_MEDIA / OFFICIAL_LINK
    private String completeness;    // COMPLETE / PARTIAL / UNAVAILABLE
    private String branchScope;
    private String checkedAt;
    private String checkedBy;
    private String note;

    public MenuAsset() {
    }

    /**
     * Precondition: path is relative; displayMode set by the loader's rules.
     * Postcondition: holds one menu_assets row.
     */
    public MenuAsset(String assetId, String restaurantId, String menuVersion, int pageIndex,
                     int pageTotal, String assetType, String path, String sourceType,
                     String sourceUrl, String permission, String displayMode,
                     String completeness, String branchScope, String checkedAt,
                     String checkedBy, String note) {
        this.assetId = assetId;
        this.restaurantId = restaurantId;
        this.menuVersion = menuVersion;
        this.pageIndex = pageIndex;
        this.pageTotal = pageTotal;
        this.assetType = assetType;
        this.path = path;
        this.sourceType = sourceType;
        this.sourceUrl = sourceUrl;
        this.permission = permission;
        this.displayMode = displayMode;
        this.completeness = completeness;
        this.branchScope = branchScope;
        this.checkedAt = checkedAt;
        this.checkedBy = checkedBy;
        this.note = note;
    }

    /** True when the permission allows hosting under /media/. */
    public boolean permissionAllowsHosting() {
        return PERM_OWNER.equals(permission) || PERM_TEAM.equals(permission)
                || PERM_LICENSED.equals(permission);
    }

    public String getAssetId() { return assetId; }
    public void setAssetId(String v) { this.assetId = v; }
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getMenuVersion() { return menuVersion; }
    public void setMenuVersion(String v) { this.menuVersion = v; }
    public int getPageIndex() { return pageIndex; }
    public void setPageIndex(int v) { this.pageIndex = v; }
    public int getPageTotal() { return pageTotal; }
    public void setPageTotal(int v) { this.pageTotal = v; }
    public String getAssetType() { return assetType; }
    public void setAssetType(String v) { this.assetType = v; }
    public String getPath() { return path; }
    public void setPath(String v) { this.path = v; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String v) { this.sourceType = v; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String v) { this.sourceUrl = v; }
    public String getPermission() { return permission; }
    public void setPermission(String v) { this.permission = v; }
    public String getDisplayMode() { return displayMode; }
    public void setDisplayMode(String v) { this.displayMode = v; }
    public String getCompleteness() { return completeness; }
    public void setCompleteness(String v) { this.completeness = v; }
    public String getBranchScope() { return branchScope; }
    public void setBranchScope(String v) { this.branchScope = v; }
    public String getCheckedAt() { return checkedAt; }
    public void setCheckedAt(String v) { this.checkedAt = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }
    public String getNote() { return note; }
    public void setNote(String v) { this.note = v; }

    @Override
    public String toString() {
        return assetId + " " + restaurantId + " p" + pageIndex + "/" + pageTotal
                + " " + displayMode;
    }
}
