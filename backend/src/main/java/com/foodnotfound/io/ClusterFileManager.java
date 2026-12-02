package com.foodnotfound.io;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.service.ClusterLookup;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Load the finalized cluster table independently from assignment zones. */
public final class ClusterFileManager {
    private static final String SCHEMA = "#schema=cluster_assignments.v1|source=teamlead-geography";
    private static final String HEADER = "restaurantId|clusterId|status";
    private static final String VERSION = "previewSha256=";

    /**
     * Precondition: knownIds contains the distinct active dataset IDs up to knownCount.
     * Postcondition: every known ID is assigned exactly once, or a missing file yields an empty lookup.
     */
    public ClusterLookup load(Path file, String[] knownIds, int knownCount) {
        if (Files.notExists(file)) return ClusterLookup.empty();
        String[] ids = new String[knownCount];
        String[] clusters = new String[knownCount];
        String[] statuses = new String[knownCount];
        String[] distinct = new String[knownCount];
        boolean[] seen = new boolean[knownCount];
        int count = 0;
        int clusterCount = 0;
        String version = "";
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            if (!SCHEMA.equals(reader.readLine())) throw new DatasetException("Invalid cluster schema");
            String line;
            while ((line = reader.readLine()) != null && line.startsWith("#")) {
                for (String part : line.split("\\|", -1)) {
                    if (part.startsWith(VERSION)) version = part.substring(VERSION.length());
                }
            }
            if (!HEADER.equals(line) || !version.matches("[0-9a-f]{64}")) {
                throw new DatasetException("Invalid cluster header or dataset version");
            }
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#")) continue;
                String[] fields = line.split("\\|", -1);
                if (fields.length != 3 || fields[1].isBlank() || !"WALKING_UNVERIFIED".equals(fields[2])) {
                    throw new DatasetException("Invalid cluster assignment row");
                }
                int known = indexOf(knownIds, knownCount, fields[0]);
                if (known < 0 || seen[known]) throw new DatasetException("Unknown or duplicate cluster outlet " + fields[0]);
                seen[known] = true;
                ids[count] = fields[0];
                clusters[count] = fields[1];
                statuses[count++] = fields[2];
                if (indexOf(distinct, clusterCount, fields[1]) < 0) distinct[clusterCount++] = fields[1];
            }
        } catch (IOException error) {
            throw new DatasetException("Unable to read cluster assignments", error);
        }
        if (count != knownCount) throw new DatasetException("Missing cluster assignments");
        return new ClusterLookup(ids, clusters, statuses, clusterCount, version);
    }

    private static int indexOf(String[] values, int count, String target) {
        for (int i = 0; i < count; i++) {
            if (target.equals(values[i])) return i;
        }
        return -1;
    }
}

