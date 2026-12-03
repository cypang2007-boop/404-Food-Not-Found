package com.foodnotfound.pipeline;

/**
 * One raw Overpass record (Phase 3a): the parsed fields of one CSV row, before
 * any validation. Identity in this phase is the OSM key ("node:123").
 *
 * Fields follow plan Section 8's data dictionary where the raw CSV provides
 * them; everything the CSV lacks stays empty/unknown (rule 7: unknown stays
 * unknown — never invent values).
 */
public class OsmCandidate {

    public static final String COORD_BASIS_NODE = "NODE";
    public static final String COORD_BASIS_WAY_CENTRE = "WAY_CENTRE";
    public static final String COORD_BASIS_RELATION_CENTRE = "RELATION_CENTRE";

    private final String osmType;   // "node", "way" or "relation"
    private final long osmId;
    private final double lat;
    private final double lon;
    private final String coordBasis;
    private final String name;            // name, else name:en, else name:ms
    private final String altNames;        // alt_name as-is (may be empty)
    private final String brand;
    private final String amenity;
    private final String shop;
    private final String cuisineRaw;      // raw cuisine tag, split happens in Phase 3c
    private final String dietHalal;       // raw diet:halal value
    private final String dietVegetarian;  // raw diet:vegetarian value
    private final String address;         // addr:* parts joined with ", "
    private final String openingHoursRaw; // raw opening_hours, never interpreted in V1
    private final String website;         // website, else contact:website
    private final String checkDate;

    /**
     * Full constructor; the parser fills every field from the CSV row.
     * Precondition: osmType is one of node/way/relation; missing text fields are
     * "" (never null) so callers can use equals/isEmpty freely.
     * Postcondition: osmKey() returns "<osmType>:<osmId>".
     */
    public OsmCandidate(String osmType, long osmId, double lat, double lon, String coordBasis,
                        String name, String altNames, String brand, String amenity, String shop,
                        String cuisineRaw, String dietHalal, String dietVegetarian, String address,
                        String openingHoursRaw, String website, String checkDate) {
        this.osmType = osmType == null ? "" : osmType;
        this.osmId = osmId;
        this.lat = lat;
        this.lon = lon;
        this.coordBasis = coordBasis == null ? "" : coordBasis;
        this.name = name == null ? "" : name;
        this.altNames = altNames == null ? "" : altNames;
        this.brand = brand == null ? "" : brand;
        this.amenity = amenity == null ? "" : amenity;
        this.shop = shop == null ? "" : shop;
        this.cuisineRaw = cuisineRaw == null ? "" : cuisineRaw;
        this.dietHalal = dietHalal == null ? "" : dietHalal;
        this.dietVegetarian = dietVegetarian == null ? "" : dietVegetarian;
        this.address = address == null ? "" : address;
        this.openingHoursRaw = openingHoursRaw == null ? "" : openingHoursRaw;
        this.website = website == null ? "" : website;
        this.checkDate = checkDate == null ? "" : checkDate;
    }

    /** Stable identity of a record in this phase, e.g. "node:1234567". */
    public String osmKey() {
        return osmType + ":" + osmId;
    }

    public String getOsmType() { return osmType; }
    public long getOsmId() { return osmId; }
    public double getLat() { return lat; }
    public double getLon() { return lon; }
    public String getCoordBasis() { return coordBasis; }
    public String getName() { return name; }
    public String getAltNames() { return altNames; }
    public String getBrand() { return brand; }
    public String getAmenity() { return amenity; }
    public String getShop() { return shop; }
    public String getCuisineRaw() { return cuisineRaw; }
    public String getDietHalal() { return dietHalal; }
    public String getDietVegetarian() { return dietVegetarian; }
    public String getAddress() { return address; }
    public String getOpeningHoursRaw() { return openingHoursRaw; }
    public String getWebsite() { return website; }
    public String getCheckDate() { return checkDate; }

    /**
     * True when the record carries usable coordinates (both present and parseable
     * — the parser stores 0/0 sentinel for empty).
     * Postcondition: false for missing lat or lon.
     */
    public boolean hasCoordinates() {
        // 0/0 is the "empty" sentinel: a real KL restaurant is never at exactly
        // (0, 0) (Null Island), so the classifier treats it as missing (plan 10.3).
        return !(lat == 0.0 && lon == 0.0);
    }

    /**
     * Human-readable one-line summary (WIX1002 toString topic).
     * Postcondition: non-null, mentions key, name and coordinates.
     */
    @Override
    public String toString() {
        return osmKey() + " \"" + name + "\" (" + lat + ", " + lon + ") " + coordBasis
                + (cuisineRaw.isEmpty() ? "" : " cuisine=" + cuisineRaw);
    }

    /**
     * Identity is the OSM key alone (same element = same record, plan Section 11).
     * Precondition: obj may be null or any type.
     * Postcondition: true only for an OsmCandidate with the same osmKey.
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof OsmCandidate)) {
            return false;
        }
        OsmCandidate other = (OsmCandidate) obj;
        return this.osmKey().equals(other.osmKey());
    }

    @Override
    public int hashCode() {
        return osmKey().hashCode();
    }
}
