package com.foodnotfound.model;

/**
 * One row of data/price_items.txt (plan §14.3): one dish VARIANT (S/M/L of one
 * dish are separate rows sharing a dishId). Prices are integer sen.
 *
 * Eligibility for bands/budgets (Phase 5 §14.4): mealType=MAIN,
 * portionClass=STANDARD_SINGLE, portionEvidence != NONE, priceSen > 0, not
 * promo, servesPeople empty or 1. Drinks, snacks, desserts, promos and sharing
 * dishes never set bands.
 */
public class MenuItem {

    public static final String MEAL_MAIN = "MAIN";
    public static final String MEAL_LIGHT = "LIGHT";
    public static final String MEAL_SNACK = "SNACK";
    public static final String MEAL_DESSERT = "DESSERT";
    public static final String MEAL_DRINK = "DRINK";
    public static final String MEAL_SIDE = "SIDE";

    public static final String EVIDENCE_LABELLED = "LABELLED_ON_MENU";
    public static final String EVIDENCE_STAFF = "STAFF_CONFIRMED";
    public static final String EVIDENCE_PHOTO = "SEEN_IN_PHOTO";
    public static final String EVIDENCE_CONVENTIONAL = "CONVENTIONAL_SINGLE_SERVE";
    public static final String EVIDENCE_NONE = "NONE";

    public static final String PORTION_STANDARD = "STANDARD_SINGLE";
    public static final String PORTION_SNACK = "SNACK_SIZE";
    public static final String PORTION_CHILD = "CHILD_SIZE";
    public static final String PORTION_SHARING = "SHARING";
    public static final String PORTION_UNKNOWN = "UNKNOWN";

    private String itemId;
    private String restaurantId;
    private String dishId;          // <restaurantId>-D###; variants share it
    private String dishName;
    private String dishType;        // empty until R3 vocabulary
    private String mealType;        // MAIN / LIGHT / SNACK / DESSERT / DRINK / SIDE
    private String variantLabel;    // e.g. "Regular"
    private String portionClass;
    private String portionEvidence; // EVIDENCE_* values above
    private String servesPeople;    // "" or an integer >= 1
    private int priceSen;           // integer sen; loader rejects <= 0 or > 200000
    private boolean promo;
    private String promoUntil;
    private String scope;           // OUTLET / BRAND / BRANCH_LIST
    private String scopeNote;
    private String sourceType;
    private String sourceRef;
    private String menuAssetId;
    private String checkedAt;
    private String checkedBy;

    public MenuItem() {
    }

    /**
     * Precondition: priceSen > 0; arrays/strings non-null (empty = unknown).
     * Postcondition: holds one price_items row exactly as loaded.
     */
    public MenuItem(String itemId, String restaurantId, String dishId, String dishName,
                    String dishType, String mealType, String variantLabel, String portionClass,
                    String portionEvidence, String servesPeople, int priceSen, boolean promo,
                    String promoUntil, String scope, String scopeNote, String sourceType,
                    String sourceRef, String menuAssetId, String checkedAt, String checkedBy) {
        this.itemId = itemId;
        this.restaurantId = restaurantId;
        this.dishId = dishId;
        this.dishName = dishName;
        this.dishType = dishType;
        this.mealType = mealType;
        this.variantLabel = variantLabel;
        this.portionClass = portionClass;
        this.portionEvidence = portionEvidence;
        this.servesPeople = servesPeople;
        this.priceSen = priceSen;
        this.promo = promo;
        this.promoUntil = promoUntil;
        this.scope = scope;
        this.scopeNote = scopeNote;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.menuAssetId = menuAssetId;
        this.checkedAt = checkedAt;
        this.checkedBy = checkedBy;
    }

    /**
     * True when this variant can set a band or count for a budget (plan 14.4):
     * MAIN, STANDARD_SINGLE, evidence != NONE, priced, not promo, serves 1/empty.
     * Precondition: fields loaded.
     * Postcondition: a pure eligibility check; price never decides it here.
     */
    public boolean isEligibleForBands() {
        if (!MEAL_MAIN.equals(mealType) || !PORTION_STANDARD.equals(portionClass)) {
            return false;
        }
        if (!("LABELLED_ON_MENU".equals(portionEvidence) || "STAFF_CONFIRMED".equals(portionEvidence)
                || "SEEN_IN_PHOTO".equals(portionEvidence) || "CONVENTIONAL_SINGLE_SERVE".equals(portionEvidence))) {
            return false;
        }
        if (priceSen <= 0 || promo) {
            return false;
        }
        if (servesPeople != null && !servesPeople.isEmpty() && !"1".equals(servesPeople.trim())) {
            return false;
        }
        return true;
    }

    public String getItemId() { return itemId; }
    public void setItemId(String v) { this.itemId = v; }
    public String getRestaurantId() { return restaurantId; }
    public void setRestaurantId(String v) { this.restaurantId = v; }
    public String getDishId() { return dishId; }
    public void setDishId(String v) { this.dishId = v; }
    public String getDishName() { return dishName; }
    public void setDishName(String v) { this.dishName = v; }
    public String getDishType() { return dishType; }
    public void setDishType(String v) { this.dishType = v; }
    public String getMealType() { return mealType; }
    public void setMealType(String v) { this.mealType = v; }
    public String getVariantLabel() { return variantLabel; }
    public void setVariantLabel(String v) { this.variantLabel = v; }
    public String getPortionClass() { return portionClass; }
    public void setPortionClass(String v) { this.portionClass = v; }
    public String getPortionEvidence() { return portionEvidence; }
    public void setPortionEvidence(String v) { this.portionEvidence = v; }
    public String getServesPeople() { return servesPeople; }
    public void setServesPeople(String v) { this.servesPeople = v; }
    public int getPriceSen() { return priceSen; }
    public void setPriceSen(int v) { this.priceSen = v; }
    public boolean isPromo() { return promo; }
    public void setPromo(boolean v) { this.promo = v; }
    public String getPromoUntil() { return promoUntil; }
    public void setPromoUntil(String v) { this.promoUntil = v; }
    public String getScope() { return scope; }
    public void setScope(String v) { this.scope = v; }
    public String getScopeNote() { return scopeNote; }
    public void setScopeNote(String v) { this.scopeNote = v; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String v) { this.sourceType = v; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String v) { this.sourceRef = v; }
    public String getMenuAssetId() { return menuAssetId; }
    public void setMenuAssetId(String v) { this.menuAssetId = v; }
    public String getCheckedAt() { return checkedAt; }
    public void setCheckedAt(String v) { this.checkedAt = v; }
    public String getCheckedBy() { return checkedBy; }
    public void setCheckedBy(String v) { this.checkedBy = v; }

    @Override
    public String toString() {
        return itemId + " " + dishName + " " + variantLabel + " " + priceSen + "sen";
    }
}
