package com.foodnotfound.model;

/**
 * One row of data/reference_points.txt: a coverage origin / boundary point (plan Section 0.5).
 *
 * role and status are kept as String constants (not enums) so that a future role
 * (e.g. ORIGIN_ONLY, already allowed by the file format) needs no code change —
 * the service only *checks* the string values.
 */
public class ReferencePoint {

    // Roles (plan Section 0.5 / Framework V3): only enabled BOUNDARY_AND_ORIGIN
    // points define the 5 km coverage union.
    public static final String ROLE_BOUNDARY_AND_ORIGIN = "BOUNDARY_AND_ORIGIN";
    public static final String ROLE_ORIGIN_ONLY = "ORIGIN_ONLY";

    // Verification status of the coordinates themselves.
    public static final String STATUS_OSM_SUPPORTED = "OSM_SUPPORTED";

    // Static counter: how many ReferencePoint objects have ever been created.
    // Demonstrates a static variable (WIX1002 topic); also useful for debugging.
    private static int createdCount = 0;

    private final String originId;
    private final String name;
    private final double lat;
    private final double lon;
    private final String type;        // MAIN_GATE or COLLEGE_ENTRANCE
    private final String role;        // BOUNDARY_AND_ORIGIN or ORIGIN_ONLY
    private final double radiusKm;
    private final boolean enabled;
    private final String source;      // OSM element the coordinate came from
    private final String coordMethod; // NODE or WAY_BBOX_CENTRE
    private final String status;
    private final String checkedAt;
    private final String accessNote;  // access is NOT verified; display-only

    /**
     * Full constructor from one row of reference_points.txt.
     * Precondition: all parameters non-null (empty String allowed for unknown
     * text fields); lat/lon are valid degrees; radiusKm > 0.
     * Postcondition: this ReferencePoint holds exactly the given values and the
     * class-wide createdCount has increased by one.
     */
    public ReferencePoint(String originId, String name, double lat, double lon,
                          String type, String role, double radiusKm, boolean enabled,
                          String source, String coordMethod, String status,
                          String checkedAt, String accessNote) {
        this.originId = originId;
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.type = type;
        this.role = role;
        this.radiusKm = radiusKm;
        this.enabled = enabled;
        this.source = source;
        this.coordMethod = coordMethod;
        this.status = status;
        this.checkedAt = checkedAt;
        this.accessNote = accessNote;
        createdCount++;
    }

    /**
     * Copy constructor (WIX1002 topic): builds a new, independent ReferencePoint
     * with the same values as the given one. Used by services that must not let
     * callers mutate a shared row by reference.
     * Precondition: other is not null.
     * Postcondition: this new object equals other (equals() returns true) but
     * is a distinct object (== is false).
     */
    public ReferencePoint(ReferencePoint other) {
        this(other.originId, other.name, other.lat, other.lon, other.type, other.role,
                other.radiusKm, other.enabled, other.source, other.coordMethod,
                other.status, other.checkedAt, other.accessNote);
    }

    public String getOriginId() { return originId; }
    public String getName() { return name; }
    public double getLat() { return lat; }
    public double getLon() { return lon; }
    public String getType() { return type; }
    public String getRole() { return role; }
    public double getRadiusKm() { return radiusKm; }
    public boolean isEnabled() { return enabled; }
    public String getSource() { return source; }
    public String getCoordMethod() { return coordMethod; }
    public String getStatus() { return status; }
    public String getCheckedAt() { return checkedAt; }
    public String getAccessNote() { return accessNote; }

    /** How many ReferencePoint objects have been created since program start. */
    public static int getCreatedCount() { return createdCount; }

    /**
     * A point is a coverage origin only when enabled AND role is BOUNDARY_AND_ORIGIN.
     * Precondition: role was set by the loader from the file's controlled values.
     * Postcondition: returns true exactly for points that define the 5 km union.
     */
    public boolean isCoverageOrigin() {
        return enabled && ROLE_BOUNDARY_AND_ORIGIN.equals(role);
    }

    /**
     * Human-readable one-line summary (WIX1002 toString topic). Never includes
     * anything private — all fields here come from a public data file anyway.
     * Postcondition: returns a non-null String like
     * "G06 KK13 entrance (3.118894, 101.638944) BOUNDARY_AND_ORIGIN 5km enabled".
     */
    @Override
    public String toString() {
        return originId + " " + name + " (" + lat + ", " + lon + ") " + role
                + " " + (int) radiusKm + "km " + (enabled ? "enabled" : "disabled");
    }

    /**
     * Two reference points are equal when they describe the same origin: same
     * originId AND the same coordinates (WIX1002 equals topic). Names and access
     * notes can be reworded between file versions without changing identity.
     * Precondition: obj may be null or of any type.
     * Postcondition: true only for a ReferencePoint with the same originId and
     * identical lat/lon values; consistent with hashCode().
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof ReferencePoint)) {
            return false;
        }
        ReferencePoint other = (ReferencePoint) obj;
        return this.originId.equals(other.originId)
                && Double.compare(this.lat, other.lat) == 0
                && Double.compare(this.lon, other.lon) == 0;
    }

    /** Equal objects must have equal hash codes (pairs with equals above). */
    @Override
    public int hashCode() {
        int result = originId.hashCode();
        long latBits = Double.doubleToLongBits(lat);
        long lonBits = Double.doubleToLongBits(lon);
        result = 31 * result + (int) (latBits ^ (latBits >>> 32));
        result = 31 * result + (int) (lonBits ^ (lonBits >>> 32));
        return result;
    }
}
