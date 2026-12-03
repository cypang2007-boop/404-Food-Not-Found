package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.pipeline.CardLabelBuilder;
import com.foodnotfound.pipeline.RestaurantClassifier;
import com.foodnotfound.pipeline.RestaurantClassifier.Classification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Phase 3c tests for CardLabelBuilder (plan 14.3 rule 12). */
class CardLabelBuilderTest {

    /** Build a Classification from raw value arrays (test helper). */
    private static Classification make(String[] categoryIds, String[] categoryEvidence,
                                       String[] cuisines, String[] cuisineEvidence,
                                       String[] dishTypes, String[] mealTypes,
                                       String establishmentType) {
        return new Classification(categoryIds, categoryEvidence, cuisines, cuisineEvidence,
                dishTypes, mealTypes, new String[0], new String[0], establishmentType,
                "", "", new String[] {"PX"});
    }

    @Test
    void atMostFiveLabelsNeverPadded() {
        String[] cuisines = {"Japanese", "Korean", "Thai", "Italian", "Western", "Indian"};
        String[] evidence = new String[6];
        for (int i = 0; i < 6; i++) evidence[i] = RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED;
        String[] dishes = {"Sushi", "Ramen", "Burger", "Pizza", "Steak", "Noodles"};
        String[] meals = {"MAIN", "DESSERT", "DRINK"};
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C05"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                cuisines, evidence, dishes, meals, RestaurantClassifier.EST_RESTAURANT));
        assertTrue(labels.length <= 5, "hard cap 5");
        // All labels distinct (no duplicates even with 6 cuisines available).
        for (int i = 0; i < labels.length; i++) {
            for (int j = i + 1; j < labels.length; j++) {
                assertFalse(labels[i].equals(labels[j]), "labels distinct: " + labels[i]);
            }
        }
    }

    @Test
    void sparseEvidenceGivesFewerLabelsNoPadding() {
        String[] labels = CardLabelBuilder.build(make(
                new String[0], new String[0], new String[0], new String[0],
                new String[0], new String[0], RestaurantClassifier.EST_OTHER));
        assertEquals(0, labels.length, "no evidence -> no labels, never padded");
    }

    @Test
    void nameInferredLabelCarriesLikelyNotVerified() {
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C05"}, new String[] {RestaurantClassifier.EVIDENCE_NAME_INFERRED},
                new String[] {"Japanese"}, new String[] {RestaurantClassifier.EVIDENCE_NAME_INFERRED},
                new String[0], new String[0], RestaurantClassifier.EST_RESTAURANT));
        assertEquals(1, labels.length);
        assertEquals("Likely Japanese - not verified", labels[0]);
    }

    @Test
    void tagEvidenceLabelPlain() {
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C05"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"Japanese"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"SUSHI"}, new String[] {"MAIN"}, RestaurantClassifier.EST_RESTAURANT));
        // Order: cuisine -> dish -> meal type: Japanese, Sushi, Meals.
        assertEquals(3, labels.length);
        assertEquals("Japanese", labels[0]);
        assertEquals("Sushi", labels[1]);
        assertEquals("Meals", labels[2]);
    }

    @Test
    void cafeFormatLabel() {
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C06", "S_CAFE"},
                new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED,
                        RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"Coffee"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[0], new String[] {"DRINK"}, RestaurantClassifier.EST_CAFE));
        // Coffee, Drinks, Cafe - distinct, ordered.
        assertEquals(3, labels.length);
        assertEquals("Coffee", labels[0]);
        assertEquals("Drinks", labels[1]);
        assertEquals("Cafe", labels[2]);
    }

    @Test
    void dessertMealLabelDistinctFromCuisine() {
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C04"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"Dessert"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[0], new String[] {"DESSERT"}, RestaurantClassifier.EST_OTHER));
        // "Dessert" cuisine then "Desserts" meal label: distinct strings, both kept.
        assertEquals(2, labels.length);
        assertEquals("Dessert", labels[0]);
        assertEquals("Desserts", labels[1]);
    }

    // ---------- R2 spec 2.5 tests ----------

    @Test
    void plainRestaurantWithNothingGetsFallbackLabel() {
        // Zero evidence otherwise -> the one honest "Restaurant" label.
        String[] labels = CardLabelBuilder.build(make(
                new String[0], new String[0], new String[0], new String[0],
                new String[0], new String[0], RestaurantClassifier.EST_RESTAURANT));
        assertEquals(1, labels.length);
        assertEquals(CardLabelBuilder.RESTAURANT_FALLBACK_LABEL, labels[0]);
        assertEquals("Restaurant", labels[0]);
    }

    @Test
    void fallbackNotUsedWhenOtherLabelsExist() {
        // A restaurant with a cuisine never gets the fallback label.
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C01"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"Malaysian"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[0], new String[0], RestaurantClassifier.EST_RESTAURANT));
        assertEquals(1, labels.length);
        assertEquals("Malaysian", labels[0]);
    }

    @Test
    void fallbackNotUsedForOtherEstablishments() {
        // A cafe with no evidence gets NO labels (no fallback: not a restaurant).
        String[] labels = CardLabelBuilder.build(make(
                new String[0], new String[0], new String[0], new String[0],
                new String[0], new String[0], RestaurantClassifier.EST_CAFE));
        // Cafe format label applies (establishment is evidence).
        assertEquals(1, labels.length);
        assertEquals("Cafe", labels[0], "format label from the establishment, not the fallback");
    }

    @Test
    void halalTagLabelWording() {
        String[] labels = CardLabelBuilder.build(new RestaurantClassifier.Classification(
                new String[0], new String[0], new String[0], new String[0],
                new String[0], new String[0], new String[0],
                new String[] {RestaurantClassifier.TAG_HALAL_OSM},
                RestaurantClassifier.EST_RESTAURANT, "", "",
                new String[] {"PX"}));
        // The halal label already exists, so the CatalogRestaurant fallback is NOT
        // added (fallback only fires on an otherwise-empty card).
        assertEquals(1, labels.length);
        assertEquals("Halal-tagged (OSM)", labels[0]);
    }

    @Test
    void vegetarianTagLabelWording() {
        String[] labels = CardLabelBuilder.build(new RestaurantClassifier.Classification(
                new String[0], new String[0], new String[0], new String[0],
                new String[0], new String[0], new String[0],
                new String[] {RestaurantClassifier.TAG_VEGETARIAN_OSM},
                RestaurantClassifier.EST_RESTAURANT, "", "",
                new String[] {"PX"}));
        // One label: the vegetarian tag (the fallback only fires on empty cards).
        assertEquals(1, labels.length);
        assertEquals("Vegetarian options (OSM)", labels[0]);
    }

    @Test
    void noDuplicateLabelsCaseInsensitive() {
        // Cuisine "Burger" + dish BURGER -> one label, not two.
        String[] labels = CardLabelBuilder.build(make(
                new String[] {"C02"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"Burger"}, new String[] {RestaurantClassifier.EVIDENCE_OSM_TAG_SUPPORTED},
                new String[] {"BURGER"}, new String[] {"MAIN"}, RestaurantClassifier.EST_QUICK_SERVICE));
        boolean sawBurger = false;
        for (int i = 0; i < labels.length; i++) {
            if (labels[i].equalsIgnoreCase("Burger")) {
                assertFalse(sawBurger, "duplicate label: " + labels[i]);
                sawBurger = true;
            }
        }
        assertTrue(sawBurger, "the Burger label is present once");
    }
}
