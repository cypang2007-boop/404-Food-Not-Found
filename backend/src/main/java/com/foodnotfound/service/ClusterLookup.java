package com.foodnotfound.service;

/** Read-only membership for one finalized cluster snapshot. */
public final class ClusterLookup {
    private final String[] restaurantIds;
    private final String[] clusterIds;
    private final String[] statuses;
    private final int clusterCount;
    private final String version;

    public ClusterLookup(String[] restaurantIds, String[] clusterIds, String[] statuses,
                         int clusterCount, String version) {
        this.restaurantIds = restaurantIds.clone();
        this.clusterIds = clusterIds.clone();
        this.statuses = statuses.clone();
        this.clusterCount = clusterCount;
        this.version = version;
    }

    /** Return an empty snapshot for installations without the cluster file. */
    public static ClusterLookup empty() {
        return new ClusterLookup(new String[0], new String[0], new String[0], 0, "");
    }

    /** Look up a persistent restaurant ID in this snapshot. */
    public String getClusterId(String restaurantId) {
        int slot = find(restaurantId);
        return slot < 0 ? "" : clusterIds[slot];
    }

    /** Return the source status or an empty string for an unassigned ID. */
    public String getClusterStatus(String restaurantId) {
        int slot = find(restaurantId);
        return slot < 0 ? "" : statuses[slot];
    }

    /** Return the snapshot members of a cluster in file order. */
    public String[] getMemberIds(String clusterId) {
        String[] members = new String[restaurantIds.length];
        int count = 0;
        for (int i = 0; i < clusterIds.length; i++) {
            if (clusterIds[i].equals(clusterId)) members[count++] = restaurantIds[i];
        }
        String[] result = new String[count];
        System.arraycopy(members, 0, result, 0, count);
        return result;
    }

    public int clusterCount() { return clusterCount; }
    public int assignedCount() { return restaurantIds.length; }
    public String datasetVersion() { return version; }

    private int find(String id) {
        for (int i = 0; i < restaurantIds.length; i++) {
            if (restaurantIds[i].equals(id)) return i;
        }
        return -1;
    }
}

