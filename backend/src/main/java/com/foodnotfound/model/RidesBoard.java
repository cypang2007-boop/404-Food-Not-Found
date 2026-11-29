package com.foodnotfound.model;

/**
 * v3 GET /api/carpools/board — the live rides board (M4_PRODUCT_DIRECTION decision 1).
 * sections: "tonight" (title "Tonight", or "Today" when a group leaves before 5 pm), "tomorrow"
 * ("Tomorrow · Mon 30 Nov"), "later" ("Later this week", day 2–6) and "next" ("Next week", day 7–14);
 * empty sections are left out. popularAreas: one-tap area chips. total: groups across all sections.
 * Cards are GroupSummary — never member IDs (#12).
 */
public record RidesBoard(Section[] sections, String[] popularAreas, int total) {
 public record Section(String key, String title, GroupSummary[] groups) {}
}
