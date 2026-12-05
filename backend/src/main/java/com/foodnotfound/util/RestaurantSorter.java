package com.foodnotfound.util;

import com.foodnotfound.pipeline.OsmCandidate;

/**
 * Hand-written STABLE merge sort for candidate arrays (plan Section 16.3,
 * WIX1002 arrays topic). No Comparator, no lambda, no Arrays.sort: the compare
 * logic is an explicit method so a first-year reader sees the whole algorithm.
 *
 * Phase 3b uses LATITUDE (the sweep line) and OSM_KEY (Stage A); Phase 5 will
 * reuse NAME and distance modes for search sorting.
 */
public final class RestaurantSorter {

    public static final String SORT_LATITUDE = "LATITUDE";
    public static final String SORT_OSM_KEY = "OSM_KEY";
    public static final String SORT_NAME = "NAME";

    private RestaurantSorter() {
        // static-only class: never instantiated
    }

    /**
     * Sort the first count entries of the array in place (stable: equal
     * elements keep their original relative order).
     * Precondition: items is non-null; count <= items.length; mode is one of
     * the SORT_ constants.
     * Postcondition: items[0..count-1] is sorted ascending by the mode.
     */
    public static void mergeSort(OsmCandidate[] items, int count, String mode) {
        if (count < 2) {
            return; // empty or one element: already sorted
        }
        OsmCandidate[] buffer = new OsmCandidate[count];
        mergeSortRange(items, buffer, 0, count - 1, mode);
    }

    /** Recursive half: sort [low..high], then merge. */
    private static void mergeSortRange(OsmCandidate[] items, OsmCandidate[] buffer,
                                       int low, int high, String mode) {
        if (low >= high) {
            return;
        }
        int mid = low + (high - low) / 2;
        mergeSortRange(items, buffer, low, mid, mode);
        mergeSortRange(items, buffer, mid + 1, high, mode);
        merge(items, buffer, low, mid, high, mode);
    }

    /**
     * Merge two sorted halves [low..mid] and [mid+1..high] into one sorted run.
     * Stability: when compare == 0, the LEFT element is taken first.
     */
    private static void merge(OsmCandidate[] items, OsmCandidate[] buffer,
                              int low, int mid, int high, String mode) {
        int left = low;
        int right = mid + 1;
        int out = low;
        while (left <= mid && right <= high) {
            if (compare(items[left], items[right], mode) <= 0) {
                buffer[out++] = items[left++];   // left first on ties -> stable
            } else {
                buffer[out++] = items[right++];
            }
        }
        while (left <= mid) {
            buffer[out++] = items[left++];
        }
        while (right <= high) {
            buffer[out++] = items[right++];
        }
        // Copy the merged run back into the visible array.
        System.arraycopy(buffer, low, items, low, high - low + 1);
    }

    /**
     * Compare two candidates by the sort mode (negative = a first).
     * Precondition: mode is one of the SORT_ constants.
     * Postcondition: returns <0, 0 or >0 consistently for the mode.
     */
    public static int compare(OsmCandidate a, OsmCandidate b, String mode) {
        if (SORT_LATITUDE.equals(mode)) {
            return Double.compare(a.getLat(), b.getLat());
        }
        if (SORT_OSM_KEY.equals(mode)) {
            return a.osmKey().compareTo(b.osmKey());
        }
        // NAME: case-insensitive; ties broken later by the caller's stable order.
        return a.getName().toLowerCase().compareTo(b.getName().toLowerCase());
    }
}
