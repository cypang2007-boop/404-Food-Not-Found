package com.foodnotfound.model;

/**
 * One row of data/storefront_photos.txt: the primary storefront photo for one
 * outlet. Team-taken, landscape, no identifiable faces/plates,
 * branchVerified and privacyChecked both true before submission.
 */
public class StorefrontPhoto {

    private String photoId;
    private String restaurantId;
    private String path;            // relative, inside app.media-dir
    private String photographer;
    private String permission;
    private String captureDate;
    private boolean branchVerified;
    private boolean privacyChecked;
    private String checkedBy;
    private String note;

    public StorefrontPhoto() {
    }

    /**
     * Precondition: path relative; flags parsed from the TXT true/false values.
     * Postcondition: holds one storefront_photos row.
     */
    public StorefrontPhoto(String photoId, String restaurantId, String path,
                           String photographer, String permission, String captureDate,
                           boolean branchVerified, boolean privacyChecked, String checkedBy,
                           String note) {
        this.photoId = photoId;
        this.restaurantId = restaurantId;
        this.path = path;
        this.photographer = photographer;
        this.permission = permission;
        this.captureDate = captureDate;
        this.branchVerified = branchVerified;
        this.privacyChecked = privacyChecked;
        this.checkedBy = checkedBy;
        this.note = note;
    }

    public String getPhotoId() { return photoId; }
    public void setPhotoId(String v) { this.photoId = v; }
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getPath() { return path; }
    public void setPath(String v) { this.path = v; }
    public String getPhotographer() { return photographer; }
    public void setPhotographer(String v) { this.photographer = v; }
    public String getPermission() { return permission; }
    public void setPermission(String v) { this.permission = v; }
    public String getCaptureDate() { return captureDate; }
    public void setCaptureDate(String v) { this.captureDate = v; }
    public boolean isBranchVerified() { return branchVerified; }
    public void setBranchVerified(boolean v) { this.branchVerified = v; }
    public boolean isPrivacyChecked() { return privacyChecked; }
    public void setPrivacyChecked(boolean v) { this.privacyChecked = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }
    public String getNote() { return note; }
    public void setNote(String v) { this.note = v; }

    @Override
    public String toString() {
        return photoId + " " + restaurantId + " " + path;
    }
}
