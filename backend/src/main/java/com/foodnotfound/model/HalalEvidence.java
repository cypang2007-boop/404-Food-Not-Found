package com.foodnotfound.model;

/**
 * One row of data/dietary_evidence.txt (plan §13.4): a single piece of halal
 * evidence for an outlet. The HalalResolver combines rows into one status.
 *
 * Tiers: T1 = valid certificate (HALAL_DIRECTORY / CERTIFICATE_ON_SITE with a
 * certificate number and unexpired validUntil); T2 = numberless directory listing or independent evidence
 * (OFFICIAL_WEBSITE, OFFICIAL_SOCIAL, IN_PERSON_SIGNAGE, MENU_CONTENT);
 * T3 = OSM tag. A higher tier overrides a lower one.
 */
public class HalalEvidence {

    public static final String STATUS_CERTIFIED = "HALAL_CERTIFIED";
    public static final String STATUS_INDICATED = "HALAL_INDICATED";
    public static final String STATUS_NON_HALAL = "NON_HALAL";

    // Certificate sources; a numberless directory listing is T2.
    public static final String SRC_HALAL_DIRECTORY = "HALAL_DIRECTORY";
    public static final String SRC_CERTIFICATE_ON_SITE = "CERTIFICATE_ON_SITE";
    // T2 source types.
    public static final String SRC_OFFICIAL_WEBSITE = "OFFICIAL_WEBSITE";
    public static final String SRC_OFFICIAL_SOCIAL = "OFFICIAL_SOCIAL";
    public static final String SRC_IN_PERSON_SIGNAGE = "IN_PERSON_SIGNAGE";
    public static final String SRC_MENU_CONTENT = "MENU_CONTENT";
    // T3.
    public static final String SRC_OSM_TAG = "OSM_TAG";

    private String evidenceId;
    private String restaurantId;
    private String halalStatus;     // CERTIFIED / INDICATED / NON_HALAL
    private String sourceType;
    private String sourceRef;
    private String certificateNo;
    private String issuingBody;
    private String validUntil;      // ISO date; empty = no expiry stated
    private String scope;
    private String checkedAt;
    private String checkedBy;
    private String note;
    private String originalTag;     // raw OSM tag value for T3 rows
    private String evidenceStatus;  // VERIFIED / OSM_TAG_SUPPORTED / REVIEW
    private String reviewFlag;      // CONFLICT_REVIEW / CERT_EXPIRED / empty

    public HalalEvidence() {
    }

    /**
     * Precondition: all parameters non-null (empty String = unknown).
     * Postcondition: holds one evidence row exactly as loaded.
     */
    public HalalEvidence(String evidenceId, String restaurantId, String halalStatus,
                         String sourceType, String sourceRef, String certificateNo,
                         String issuingBody, String validUntil, String scope,
                         String checkedAt, String checkedBy, String note,
                         String originalTag, String evidenceStatus, String reviewFlag) {
        this.evidenceId = evidenceId;
        this.restaurantId = restaurantId;
        this.halalStatus = halalStatus;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.certificateNo = certificateNo;
        this.issuingBody = issuingBody;
        this.validUntil = validUntil;
        this.scope = scope;
        this.checkedAt = checkedAt;
        this.checkedBy = checkedBy;
        this.note = note;
        this.originalTag = originalTag;
        this.evidenceStatus = evidenceStatus;
        this.reviewFlag = reviewFlag;
    }

    /** Evidence tier: 3 (certificate) > 2 (independent) > 1 (OSM tag); 0 unknown. */
    public int tier() {
        if (SRC_HALAL_DIRECTORY.equals(sourceType)) {
            return certificateNo == null || certificateNo.isBlank() ? 2 : 3;
        }
        if (SRC_CERTIFICATE_ON_SITE.equals(sourceType)) {
            return 3;
        }
        if (SRC_OFFICIAL_WEBSITE.equals(sourceType) || SRC_OFFICIAL_SOCIAL.equals(sourceType)
                || SRC_IN_PERSON_SIGNAGE.equals(sourceType) || SRC_MENU_CONTENT.equals(sourceType)) {
            return 2;
        }
        if (SRC_OSM_TAG.equals(sourceType)) {
            return 1;
        }
        return 0;
    }

    public String getEvidenceId() { return evidenceId; }
    public void setEvidenceId(String v) { this.evidenceId = v; }
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getHalalStatus() { return halalStatus; }
    public void setHalalStatus(String v) { this.halalStatus = v; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String v) { this.sourceType = v; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String v) { this.sourceRef = v; }
    public String getCertificateNo() { return certificateNo; }
    public void setCertificateNo(String v) { this.certificateNo = v; }
    public String getIssuingBody() { return issuingBody; }
    public void setIssuingBody(String v) { this.issuingBody = v; }
    public String getValidUntil() { return validUntil; }
    public void setValidUntil(String v) { this.validUntil = v; }
    public String getScope() { return scope; }
    public void setScope(String v) { this.scope = v; }
    public String getCheckedAt() { return checkedAt; }
    public void setCheckedAt(String v) { this.checkedAt = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }
    public String getNote() { return note; }
    public void setNote(String v) { this.note = v; }
    public String getOriginalTag() { return originalTag; }
    public void setOriginalTag(String v) { this.originalTag = v; }
    public String getEvidenceStatus() { return evidenceStatus; }
    public void setEvidenceStatus(String v) { this.evidenceStatus = v; }
    public String getReviewFlag() { return reviewFlag; }
    public void setReviewFlag(String v) { this.reviewFlag = v; }

    @Override
    public String toString() {
        return evidenceId + " " + restaurantId + " " + halalStatus + " (" + sourceType + ")";
    }
}
