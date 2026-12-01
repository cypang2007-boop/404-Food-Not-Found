package com.foodnotfound.model;

/**
 * One row of data/restaurant_contacts.txt: a phone / WhatsApp / website /
 * social link for an outlet. A verified WEBSITE row overrides the OSM website
 * column for display. Chain hotlines carry scope=BRAND_HOTLINE and are never
 * copied to branches as outlet numbers.
 */
public class RestaurantContact {

    public static final String TYPE_PHONE = "PHONE";
    public static final String TYPE_WHATSAPP = "WHATSAPP";
    public static final String TYPE_WEBSITE = "WEBSITE";
    public static final String TYPE_FACEBOOK = "FACEBOOK";
    public static final String TYPE_INSTAGRAM = "INSTAGRAM";

    public static final String SCOPE_OUTLET = "OUTLET";
    public static final String SCOPE_BRAND_HOTLINE = "BRAND_HOTLINE";

    private String contactId;
    private String restaurantId;
    private String contactType;
    private String valueRaw;
    private String valueNormalized; // e.g. +60... for phones
    private String scope;
    private String sourceType;
    private String sourceRef;
    private String checkedAt;
    private String checkedBy;

    public RestaurantContact() {
    }

    /**
     * Precondition: values non-null (empty = unknown).
     * Postcondition: holds one contacts row.
     */
    public RestaurantContact(String contactId, String restaurantId, String contactType,
                             String valueRaw, String valueNormalized, String scope,
                             String sourceType, String sourceRef, String checkedAt,
                             String checkedBy) {
        this.contactId = contactId;
        this.restaurantId = restaurantId;
        this.contactType = contactType;
        this.valueRaw = valueRaw;
        this.valueNormalized = valueNormalized;
        this.scope = scope;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.checkedAt = checkedAt;
        this.checkedBy = checkedBy;
    }

    public String getContactId() { return contactId; }
    public void setContactId(String v) { this.contactId = v; }
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getContactType() { return contactType; }
    public void setContactType(String v) { this.contactType = v; }
    public String getValueRaw() { return valueRaw; }
    public void setValueRaw(String v) { this.valueRaw = v; }
    public String getValueNormalized() { return valueNormalized; }
    public void setValueNormalized(String v) { this.valueNormalized = v; }
    public String getScope() { return scope; }
    public void setScope(String v) { this.scope = v; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String v) { this.sourceType = v; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String v) { this.sourceRef = v; }
    public String getCheckedAt() { return checkedAt; }
    public void setCheckedAt(String v) { this.checkedAt = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }

    @Override
    public String toString() {
        return contactId + " " + restaurantId + " " + contactType + " " + valueNormalized;
    }
}
