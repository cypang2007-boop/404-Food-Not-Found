package com.foodnotfound.model;

/**
 * The `enrichment` block of GET /api/restaurants/{id} (plan §8): halal, menu,
 * storefront, contacts and price, joined by the permanent restaurantId.
 * Every field defaults to UNKNOWN / empty / null - nothing is invented.
 */
public class EnrichmentSummary {

    /** Halal sub-block: status, source, certificate, checks. */
    public static class HalalBlock {
        public String status = "UNKNOWN";        // resolver output
        public String tier = "";                 // T1/T2/T3 label or ""
        public String sourceType = "";
        public String evidenceStatus = "";
        public String certificateNo = "";
        public String validUntil = "";
        public String checkedAt = "";
        public String[] reviewNotes = new String[0];
        public String originalTag = "";
        public String[] reviewFlags = new String[0];
    }

    /** Menu sub-block: photo pages (photos only; price completeness is separate). */
    public static class MenuBlock {
        public String completeness = "UNKNOWN";
        public String displayMode = "";
        public String officialUrl = "";
        public PageBlock[] pages = new PageBlock[0];
        public String checkedAt = "";
    }

    /** One ordered menu page. */
    public static class PageBlock {
        public int index;
        public String url;      // /media/... for hosted, sourceUrl for links
        public String type;     // IMAGE / PDF / LINK
    }

    /** Price sub-block. */
    public static class PriceBlock {
        public String basis = "MEAL";
        public Double minRM;            // null = unknown
        public Double maxRM;            // null = unknown
        public String[] bands = new String[0];
        public String sourceType = "";
        public String checkedAt = "";
        public boolean stale;
        public String completeness = "UNKNOWN";
        public String taxMode = "UNKNOWN";
        public boolean taxKnown;
        public String reviewFlag = "";
        public String chargeStatus = "CHARGES_NOT_CONFIRMED";
        public String serviceChargeMode = PriceProfile.MODE_UNKNOWN;
        public Integer serviceChargePct; // null unless EXCLUDED with a recorded percentage
        public Integer taxPct;
        public Double payableMinRM;      // dynamic estimate, never persisted
        public Double payableMaxRM;
        public String chargeCertainty = PriceProfile.CERTAINTY_UNKNOWN;
        public String payableLabel;
        public boolean finalBillMayBeHigher = true;
        public boolean payableFormulaVerified = com.foodnotfound.service.PriceCalculator.PAYABLE_FORMULA_VERIFIED;
        public String chargeNote = "Service charge and tax not confirmed";
    }

    private HalalBlock halal = new HalalBlock();
    private MenuBlock menu = new MenuBlock();
    private StorefrontBlock storefront = null;   // null = no photo
    private ContactBlock[] contacts = new ContactBlock[0];
    private PriceBlock price = new PriceBlock();
    private LinkBlock[] socialPages = new LinkBlock[0];
    private LinkBlock[] deliveryListings = new LinkBlock[0];

    /** An outbound link and its display platform. */
    public record LinkBlock(String url, String platform) {}

    /** Storefront sub-block. */
    public static class StorefrontBlock {
        public String url;
        public String credit;
    }

    /** One contact row, display-shaped. */
    public static class ContactBlock {
        public String type;
        public String value;
        public String scope;
    }

    public HalalBlock getHalal() { return halal; }
    public void setHalal(HalalBlock v) { this.halal = v; }
    public MenuBlock getMenu() { return menu; }
    public void setMenu(MenuBlock v) { this.menu = v; }
    public StorefrontBlock getStorefront() { return storefront; }
    public void setStorefront(StorefrontBlock v) { this.storefront = v; }
    public ContactBlock[] getContacts() { return contacts; }
    public void setContacts(ContactBlock[] v) { this.contacts = v == null ? new ContactBlock[0] : v; }
    public LinkBlock[] getSocialPages() { return socialPages; }
    public void setSocialPages(LinkBlock[] v) { socialPages = v; }
    public LinkBlock[] getDeliveryListings() { return deliveryListings; }
    public void setDeliveryListings(LinkBlock[] v) { deliveryListings = v; }
    public PriceBlock getPrice() { return price; }
    public void setPrice(PriceBlock v) { this.price = v; }
}
