package com.foodnotfound.pipeline;

/**
 * Phase 3c card-label builder (plan Section 14.3 rule 12 / Section 15.3, R2
 * spec 2.5): up to 5 DISTINCT labels in the order cuisine -> distinctive dish
 * -> meal/product type (only if evidenced) -> format -> factual tags. Fewer
 * when evidence is sparse; never padded or fabricated; no duplicates
 * (case-insensitive). Name-based labels read "Likely ... - not verified".
 *
 * A plain amenity=restaurant outlet with nothing else gets the fallback label
 * "Restaurant" ONLY when it would otherwise have zero labels - one named
 * constant so the behaviour can be switched off.
 *
 * "Sweet" is allowed only when a supported dessert/sweet item exists. Never
 * infer spicy/sweet taste from Chinese or Indian alone. Subjective
 * taste/popularity labels stay with Member 3.
 */
public class CardLabelBuilder {

    /** Maximum labels on one card (plan: 4-5, hard cap 5). */
    public static final int MAX_LABELS = 5;

    /**
     * Fallback for plain amenity=restaurant outlets with no other evidence:
     * "Restaurant" (OSM_TAG_SUPPORTED). Only added when the card would
     * otherwise be empty; one constant so it can be switched off.
     */
    public static final String RESTAURANT_FALLBACK_LABEL = "Restaurant";

    /**
     * Build the labels for one classified outlet.
     * Precondition: cl is a valid Classification (arrays may be empty).
     * Postcondition: returns at most MAX_LABELS distinct labels (checked
     * case-insensitively), no padding; every NAME_INFERRED-derived label
     * carries "Likely - not verified"; factual tags read "Halal-tagged (OSM)"
     * and "Vegetarian options (OSM)".
     */
    public static String[] build(RestaurantClassifier.Classification cl) {
        String[] labels = new String[MAX_LABELS];
        int count = 0;

        // 1) Cuisine labels (up to 2, most distinctive first).
        for (int i = 0; i < cl.cuisines.length && count < 2; i++) {
            String label = cl.cuisines[i];
            if (label.isEmpty() || containsIgnoreCase(labels, count, label)) {
                continue;
            }
            if (RestaurantClassifier.EVIDENCE_NAME_INFERRED.equals(cl.cuisineEvidence[i])) {
                label = "Likely " + label + " - not verified";
            }
            labels[count++] = label;
        }

        // 2) Distinctive dish types (up to 2), title-cased for display.
        for (int i = 0; i < cl.dishTypes.length && count < 4; i++) {
            String dish = titleCase(cl.dishTypes[i]);
            if (!dish.isEmpty() && !containsIgnoreCase(labels, count, dish)) {
                labels[count++] = dish;
            }
        }

        // 3) Meal/product type, only when evidenced and adding new meaning.
        for (int i = 0; i < cl.mealTypes.length && count < MAX_LABELS; i++) {
            String meal = mealLabel(cl.mealTypes[i]);
            if (!meal.isEmpty() && !containsIgnoreCase(labels, count, meal)) {
                labels[count++] = meal;
            }
        }

        // 4) Format (Cafe, Quick service, Food court, Bakery, Ice cream shop,
        //    Kopitiam), one label.
        if (count < MAX_LABELS) {
            String format = formatLabel(cl.establishmentType, cl.nameHints);
            if (!format.isEmpty() && !containsIgnoreCase(labels, count, format)) {
                labels[count++] = format;
            }
        }

        // 5) Factual tags (from OSM diet tags only, never from names).
        for (int i = 0; i < cl.factualTags.length && count < MAX_LABELS; i++) {
            String label = factualLabel(cl.factualTags[i]);
            if (!label.isEmpty() && !containsIgnoreCase(labels, count, label)) {
                labels[count++] = label;
            }
        }

        // Fallback: a plain restaurant with no other evidence still gets ONE
        // honest label - its establishment type - instead of an empty card.
        if (count == 0 && RestaurantClassifier.EST_RESTAURANT.equals(cl.establishmentType)) {
            labels[count++] = RESTAURANT_FALLBACK_LABEL;
        }

        // Trim to exact length: sparse evidence -> fewer labels, never padded.
        String[] out = new String[count];
        System.arraycopy(labels, 0, out, 0, count);
        return out;
    }

    /** "DESSERT" -> "Desserts", "DRINK" -> "Drinks" etc. (display forms). */
    private static String mealLabel(String mealType) {
        switch (mealType) {
            case "MAIN": return "Meals";
            case "LIGHT": return "Light meals";
            case "DESSERT": return "Desserts";
            case "DRINK": return "Drinks";
            case "SNACK": return "Snacks";
            default: return "";
        }
    }

    /**
     * Establishment format shown as a card label. Kopitiam comes from the name
     * keyword rule N19 (a kopitiam name on a restaurant outlet).
     */
    private static String formatLabel(String establishmentType, String[] nameHints) {
        // Kopitiam name hint on a plain restaurant -> format label "Kopitiam".
        for (int i = 0; i < nameHints.length; i++) {
            if (nameHints[i] != null && nameHints[i].startsWith("N19:")) {
                return "Kopitiam";
            }
        }
        switch (establishmentType) {
            case RestaurantClassifier.EST_CAFE: return "Cafe";
            case RestaurantClassifier.EST_BAKERY: return "Bakery";
            case RestaurantClassifier.EST_FOOD_COURT: return "Food court";
            case RestaurantClassifier.EST_QUICK_SERVICE: return "Quick service";
            case RestaurantClassifier.EST_ICE_CREAM: return "Ice cream shop";
            default: return "";
        }
    }

    /** Factual tag display forms (plan 14.3 #9 wording). */
    private static String factualLabel(String tag) {
        if (RestaurantClassifier.TAG_HALAL_OSM.equals(tag)) {
            return "Halal-tagged (OSM)";
        }
        if (RestaurantClassifier.TAG_VEGETARIAN_OSM.equals(tag)) {
            return "Vegetarian options (OSM)";
        }
        return "";
    }

    /** Title-case a dish constant: "SUSHI" -> "Sushi", "NOODLES" -> "Noodles". */
    private static String titleCase(String constant) {
        if (constant == null || constant.isEmpty()) {
            return "";
        }
        String lower = constant.toLowerCase();
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    /** Case-insensitive duplicate check (R2 2.5: no duplicate labels). */
    private static boolean containsIgnoreCase(String[] arr, int count, String value) {
        for (int i = 0; i < count; i++) {
            if (arr[i].equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }
}
