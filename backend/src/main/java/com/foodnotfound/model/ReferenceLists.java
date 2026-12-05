package com.foodnotfound.model;

/**
 * Reference-data responses for /api/food-categories, /api/destination-zones,
 * /api/origins and /api/dataset/info: parallel String[] arrays (never
 * Collections - master rule 2) so the JSON shape is array-based.
 */
public class ReferenceLists {

    private String[] ids = new String[0];
    private String[] names = new String[0];
    private String[] extra1 = new String[0];   // type / shortLabel / accessNote
    private String[] extra2 = new String[0];   // fullLabel / carpoolAreaName

    public ReferenceLists() {
    }

    /**
     * Precondition: arrays non-null, aligned by index.
     * Postcondition: holds the lists for JSON serialization.
     */
    public ReferenceLists(String[] ids, String[] names, String[] extra1, String[] extra2) {
        this.ids = ids == null ? new String[0] : ids;
        this.names = names == null ? new String[0] : names;
        this.extra1 = extra1 == null ? new String[0] : extra1;
        this.extra2 = extra2 == null ? new String[0] : extra2;
    }

    public String[] getIds() { return ids; }
    public void setIds(String[] v) { this.ids = v; }
    public String[] getNames() { return names; }
    public void setNames(String[] v) { this.names = v; }
    public String[] getExtra1() { return extra1; }
    public void setExtra1(String[] v) { this.extra1 = v; }
    public String[] getExtra2() { return extra2; }
    public void setExtra2(String[] v) { this.extra2 = v; }
}
