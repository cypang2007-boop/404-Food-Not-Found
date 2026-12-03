package com.foodnotfound.console;

import java.util.Scanner;

import com.foodnotfound.exception.InvalidPreferenceException;
import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.model.CatalogRestaurant;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.service.CatalogManager;

/**
 * Member 2's Scanner-based workflow (plan H3): the team's single main menu
 * calls run(Scanner in) with ONE shared Scanner - this class never creates
 * its own Scanner and never closes System.in.
 *
 * Menu:
 *   1) Search by cuisine and origin
 *   2) View restaurant by ID
 *   3) Nearest origin from typed latitude/longitude
 *   0) Back
 * Invalid input re-prompts (never crashes); unknown shows are friendly; Z99
 * and PX display as UNKNOWN, never an invented value.
 */
public class RestaurantConsole {

    private final CatalogManager manager;

    public RestaurantConsole(CatalogManager manager) {
        this.manager = manager;
    }

    /**
     * Run the console loop until the user chooses 0 (Back).
     * Precondition: in is the shared Scanner (already open); manager is
     * initialised (its load may have failed - handled below).
     * Postcondition: returns when the user enters 0; System.in stays open.
     */
    public void run(Scanner in) {
        boolean running = true;
        while (running) {
            System.out.println();
            System.out.println("=== 404 Food Not Found - Food Discovery ===");
            System.out.println("1) Search by cuisine and origin");
            System.out.println("2) View restaurant by ID");
            System.out.println("3) Nearest origin from latitude/longitude");
            System.out.println("4) Search with category, price and halal options");
            System.out.println("0) Back");
            System.out.print("Choose: ");
            String line = in.nextLine().trim();
            switch (line) {
                case "1":
                    searchByCuisine(in);
                    break;
                case "2":
                    viewById(in);
                    break;
                case "3":
                    nearestOrigin(in);
                    break;
                case "4":
                    advancedSearch(in);
                    break;
                case "0":
                    running = false;
                    System.out.println("Back to the main menu.");
                    break;
                default:
                    System.out.println("Please enter 0, 1, 2, 3 or 4.");
                    break;
            }
        }
    }

    /** Menu 1: cuisine + origin search with the V1 rules. */
    private void searchByCuisine(Scanner in) {
        if (!manager.isDatasetAvailable()) {
            System.out.println("Restaurant dataset is not loaded; search unavailable.");
            return;
        }
        System.out.print("Cuisine (e.g. Japanese, or empty for any): ");
        String cuisine = in.nextLine().trim();
        System.out.print("Origin id (" + joinIds(manager.getOriginIds()) + ", or A for all): ");
        String origin = in.nextLine().trim();
        SearchCriteria criteria = new SearchCriteria();
        if (!cuisine.isEmpty()) {
            criteria.setCuisines(new String[] {cuisine});
        }
        if ("A".equalsIgnoreCase(origin) || origin.isEmpty()) {
            criteria.setOriginMode("ALL_ORIGINS");
        } else {
            criteria.setOriginMode("SELECTED");
            criteria.setOriginId(origin);
        }
        criteria.setSortBy("DISTANCE");
        criteria.setPageSize(10);
        try {
            SearchResult result = manager.search(criteria);
            printSearchResult(result);
        } catch (InvalidPreferenceException e) {
            System.out.println("Invalid search: " + e.getMessage());
        }
    }

    /** Run the extended search without closing the team's shared Scanner. */
    private void advancedSearch(Scanner in) {
        if (!manager.isDatasetAvailable()) {
            System.out.println("Restaurant dataset is not loaded; search unavailable.");
            return;
        }
        SearchCriteria criteria = new SearchCriteria();
        System.out.print("Origin ID (A for all): ");
        String origin = in.nextLine().trim();
        if (!origin.isEmpty() && !"A".equalsIgnoreCase(origin)) {
            criteria.setOriginMode("SELECTED");
            criteria.setOriginId(origin);
        }
        System.out.print("Cuisine (empty for any): ");
        String cuisine = in.nextLine().trim();
        if (!cuisine.isEmpty()) criteria.setCuisines(new String[] {cuisine});
        System.out.print("Category ID (empty for any): ");
        String category = in.nextLine().trim();
        if (!category.isEmpty()) criteria.setCategoryIds(new String[] {category});
        String band = readChoice(in, "Price band (P1-P5 or A for any): ",
                new String[] {"A", "P1", "P2", "P3", "P4", "P5"});
        if (!"A".equals(band)) criteria.setPriceBands(new String[] {band});
        String budget;
        while (true) {
            System.out.print("Maximum budget in RM (empty for none): ");
            budget = in.nextLine().trim();
            if (budget.isEmpty()) break;
            try {
                if (Double.isFinite(Double.parseDouble(budget)) && Double.parseDouble(budget) > 0) break;
            } catch (NumberFormatException invalid) {
                // The same prompt is shown again below.
            }
            System.out.println("Enter a positive number for the budget.");
        }
        if (!budget.isEmpty()) {
            criteria.setMaxBudgetRM(Double.parseDouble(budget));
            criteria.setStrictBudget("Y".equals(readChoice(in, "Strict budget (Y/N): ",
                    new String[] {"Y", "N"})));
        }
        String halal = readChoice(in, "Halal (ALL/CERTIFIED_ONLY/INCLUDE_INDICATED/NON_HALAL_ONLY): ",
                new String[] {"ALL", "CERTIFIED_ONLY", "INCLUDE_INDICATED", "NON_HALAL_ONLY"});
        criteria.setHalalFilter(halal);
        String sort = readChoice(in, "Sort (DISTANCE/PRICE/RATING/NAME/BEST_BUDGET_MATCH): ",
                new String[] {"DISTANCE", "PRICE", "RATING", "NAME", "BEST_BUDGET_MATCH"});
        criteria.setSortBy(sort);
        criteria.setPageSize(10);
        try {
            SearchResult result = manager.search(criteria);
            printSearchResult(result);
        } catch (InvalidPreferenceException invalid) {
            System.out.println(invalid.getErrorCode() + ": " + invalid.getMessage());
        }
    }

    /** Re-prompt until one of the shown values is entered. */
    private static String readChoice(Scanner in, String prompt, String[] allowed) {
        while (true) {
            System.out.print(prompt);
            String value = in.nextLine().trim().toUpperCase(java.util.Locale.ROOT);
            for (int i = 0; i < allowed.length; i++) {
                if (allowed[i].equals(value)) return value;
            }
            System.out.println("Choose one of the listed options.");
        }
    }

    /** Menu 2: view one restaurant; a wrong id is friendly, not a crash. */
    private void viewById(Scanner in) {
        if (!manager.isDatasetAvailable()) {
            System.out.println("Restaurant dataset is not loaded; lookup unavailable.");
            return;
        }
        System.out.print("Restaurant ID (e.g. R00001): ");
        String id = in.nextLine().trim();
        if (id.isEmpty()) {
            System.out.println("No ID entered.");
            return;
        }
        try {
            CatalogRestaurant r = manager.getById(id);
            printRestaurant(r);
        } catch (RestaurantNotFoundException e) {
            System.out.println("No restaurant found with ID " + id + ".");
        }
    }

    /** Menu 3: nearest origin from typed coordinates (never logged). */
    private void nearestOrigin(Scanner in) {
        try {
            System.out.print("Latitude (e.g. 3.1189): ");
            double lat = Double.parseDouble(in.nextLine().trim());
            System.out.print("Longitude (e.g. 101.6389): ");
            double lon = Double.parseDouble(in.nextLine().trim());
            com.foodnotfound.service.ReferencePointService.NearestOriginResult r =
                    manager.nearestOrigin(lat, lon, 0);
            System.out.println("Nearest origin: " + r.suggestedOriginId + " ("
                    + r.suggestedName + "), " + r.distanceKm + " km away");
            if (r.uncertain) {
                System.out.println("(suggestion is uncertain - close call or coarse accuracy)");
            }
            if (r.farFromCampus) {
                System.out.println("(you are far from campus; consider All Origins)");
            }
        } catch (NumberFormatException e) {
            System.out.println("Please enter numbers for latitude and longitude.");
        } catch (InvalidPreferenceException e) {
            System.out.println("Invalid coordinates: " + e.getMessage());
        }
    }

    /** Print a result page (first page only in this menu). */
    private void printSearchResult(SearchResult result) {
        if (result.getResults().length == 0) {
            System.out.println(result.getMessage() != null ? result.getMessage()
                    : "No outlet matched your criteria.");
            return;
        }
        System.out.println("Found " + result.getExactCount() + " outlet(s); showing page "
                + result.getPage() + " of " + Math.max(result.getPageCount(), 1) + ":");
        for (int i = 0; i < result.getResults().length; i++) {
            RestaurantMatch m = result.getResults()[i];
            System.out.println("  " + (i + 1) + ". " + m.getName() + " [" + m.getRestaurantId()
                    + "] " + m.getDistanceKm() + " km from " + m.getDistanceBasis()
                    + " - zone " + zoneDisplay(m.getZoneId())
                    + " - price " + priceDisplay(m.getPriceBandIds()));
        }
    }

    /** Full detail view for one outlet. */
    private void printRestaurant(CatalogRestaurant r) {
        System.out.println(r.getName() + "  [" + r.getRestaurantId() + "]");
        System.out.println("  Coordinates: " + r.getLat() + ", " + r.getLon()
                + " (" + r.getCoordBasis() + ")");
        System.out.println("  Zone: " + zoneDisplay(r.getZoneId()));
        System.out.println("  Price: " + priceDisplay(r.getPriceBandIds())
                + (r.isPriceKnown()
                    ? " (RM " + r.getMinPriceRM() + " - " + r.getMaxPriceRM() + ", " + r.getPriceBasis() + ")"
                    : " (not verified)"));
        System.out.print("  Categories: ");
        for (int i = 0; i < r.getCategoryIds().length; i++) {
            if (i > 0) {
                System.out.print(", ");
            }
            System.out.print(r.getCategoryIds()[i]);
        }
        System.out.println();
        System.out.print("  Cuisines: ");
        for (int i = 0; i < r.getCuisines().length; i++) {
            if (i > 0) {
                System.out.print(", ");
            }
            System.out.print(r.getCuisines()[i]);
        }
        System.out.println();
        if (!r.getAddress().isEmpty()) {
            System.out.println("  Address: " + r.getAddress());
        }
        if (!r.getWebsite().isEmpty()) {
            System.out.println("  Website: " + r.getWebsite());
        }
        if (!r.getOpeningHoursRaw().isEmpty()) {
            System.out.println("  Hours (raw): " + r.getOpeningHoursRaw());
        }
        System.out.println("  Data © OpenStreetMap contributors");
    }

    /** Z99 displays as UNKNOWN, never as a fake zone name. */
    private static String zoneDisplay(String zoneId) {
        return "Z99".equals(zoneId) ? "UNKNOWN" : zoneId;
    }

    /** PX displays as UNKNOWN, never as an invented price. */
    private static String priceDisplay(String[] priceBandIds) {
        if (priceBandIds.length == 1 && "PX".equals(priceBandIds[0])) {
            return "UNKNOWN";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < priceBandIds.length; i++) {
            if (i > 0) {
                sb.append(';');
            }
            sb.append(priceBandIds[i]);
        }
        return sb.toString();
    }

    private static String joinIds(String[] ids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(ids[i]);
        }
        return sb.toString();
    }
}
