package com.foodnotfound.service;

import java.time.LocalDate;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.foodnotfound.io.EnrichmentFileManager;
import com.foodnotfound.io.EnrichmentFileManager.OutletLink;
import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.HalalEvidence;
import com.foodnotfound.model.MenuAsset;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import com.foodnotfound.model.RestaurantContact;
import com.foodnotfound.model.StorefrontPhoto;

/**
 * Joins the enrichment data to the restaurants by permanent restaurantId
 * (the sorted-ID index lives in CatalogManager) and builds the
 * `enrichment` block for GET /api/restaurants/{id}. Loaded once at startup,
 * after the restaurant dataset. All UNKNOWN when the files are empty (today).
 *
 * Search behaviour is NOT changed here (Phase 5 owns that).
 */
@Service
public class EnrichmentService {

    @Value("${app.data-dir:../data}")
    private String dataDir;

    @Value("${app.media-dir:../media}")
    private String mediaDir;

    private final CatalogManager restaurantManager;


    private EnrichmentFileManager.EnrichmentData data =
            new EnrichmentFileManager.EnrichmentData();

    public EnrichmentService(CatalogManager restaurantManager) {
        this.restaurantManager = restaurantManager;
    }

    /**
     * Load all enrichment files (after the restaurant dataset has loaded).
     * Precondition: CatalogManager.load() ran (for the known-id set).
     * Postcondition: enrichment data available; empty files load as empty.
     */
    public void load() {
        if (!restaurantManager.isDatasetAvailable()) {
            return; // nothing to join to
        }
        // The known-id set comes from the loaded restaurants (dynamic count).
        String[] knownIds = new String[restaurantManager.getRestaurantCount()];
        for (int i = 0; i < knownIds.length; i++) {
            knownIds[i] = restaurantManager.getByIdAt(i).getRestaurantId();
        }
        EnrichmentFileManager loader = new EnrichmentFileManager();
        data = loader.loadAll(dataDir, mediaDir, knownIds, knownIds.length);
    }

    public EnrichmentFileManager.EnrichmentStats getStats() {
        return data.stats;
    }

    /**
     * Build the enrichment block for one outlet.
     * Precondition: restaurantId exists in the loaded dataset.
     * Postcondition: every sub-block present; UNKNOWN everywhere when the
     * outlet has no rows (nothing invented).
     */
    public EnrichmentSummary enrichmentFor(String restaurantId) {
        EnrichmentSummary out = new EnrichmentSummary();
        out.setHalal(halalFor(restaurantId));
        out.setMenu(menuFor(restaurantId));
        out.setStorefront(storefrontFor(restaurantId));
        out.setContacts(contactsFor(restaurantId));
        out.setSocialPages(linksFor(restaurantId, data.socialPages));
        out.setDeliveryListings(linksFor(restaurantId, data.deliveryListings));
        out.setPrice(priceFor(restaurantId));
        return out;
    }

    private static EnrichmentSummary.LinkBlock[] linksFor(String restaurantId, OutletLink[] rows) {
        EnrichmentSummary.LinkBlock[] matches = new EnrichmentSummary.LinkBlock[rows.length];
        int count = 0;
        for (OutletLink row : rows) {
            if (restaurantId.equals(row.restaurantId())) matches[count++] = row.link();
        }
        return Arrays.copyOf(matches, count);
    }

    /** Halal block: resolve the outlet's evidence rows into one status. */
    public EnrichmentSummary.HalalBlock halalFor(String restaurantId) {
        HalalEvidence[] rows = halalRowsFor(restaurantId);
        HalalResolver.Resolution r = new HalalResolver(LocalDate.now().toString()).resolve(rows, rows.length);
        EnrichmentSummary.HalalBlock block = new EnrichmentSummary.HalalBlock();
        block.status = r.status;
        block.tier = r.tier;
        block.sourceType = r.sourceType;
        block.evidenceStatus = r.evidenceStatus;
        block.certificateNo = r.certificateNo;
        block.validUntil = r.validUntil;
        block.checkedAt = r.checkedAt;
        block.reviewFlags = r.reviewFlags;
        block.reviewNotes = r.reviewNotes;
        block.originalTag = r.originalTag;
        return block;
    }

    /** Menu block: pages ordered by pageIndex, photos only. */
    private EnrichmentSummary.MenuBlock menuFor(String restaurantId) {
        EnrichmentSummary.MenuBlock block = new EnrichmentSummary.MenuBlock();
        MenuAsset[] assets = menuAssetsFor(restaurantId);
        if (assets.length == 0) {
            return block; // UNKNOWN completeness, no pages
        }
        block.completeness = assets[0].getCompleteness();
        block.displayMode = assets[0].getDisplayMode();
        block.officialUrl = assets[0].getSourceUrl();
        block.checkedAt = assets[0].getCheckedAt();
        EnrichmentSummary.PageBlock[] pages = new EnrichmentSummary.PageBlock[assets.length];
        for (int i = 0; i < assets.length; i++) {
            EnrichmentSummary.PageBlock page = new EnrichmentSummary.PageBlock();
            page.index = assets[i].getPageIndex();
            page.type = assets[i].getAssetType();
            // Hosted pages serve from /media/...; links use the source URL.
            page.url = MenuAsset.DISPLAY_HOSTED.equals(assets[i].getDisplayMode())
                    ? "/media/" + assets[i].getPath() : assets[i].getSourceUrl();
            pages[i] = page;
        }
        block.pages = pages;
        return block;
    }

    /** Storefront block or null when no photo row exists. */
    private EnrichmentSummary.StorefrontBlock storefrontFor(String restaurantId) {
        StorefrontPhoto[] rows = photosFor(restaurantId);
        if (rows.length == 0) {
            return null;
        }
        EnrichmentSummary.StorefrontBlock block = new EnrichmentSummary.StorefrontBlock();
        block.url = "/media/" + rows[0].getPath();
        block.credit = rows[0].getPhotographer();
        return block;
    }

    /** Contacts, display-shaped. */
    private EnrichmentSummary.ContactBlock[] contactsFor(String restaurantId) {
        RestaurantContact[] rows = contactsRowsFor(restaurantId);
        EnrichmentSummary.ContactBlock[] out = new EnrichmentSummary.ContactBlock[rows.length];
        for (int i = 0; i < rows.length; i++) {
            EnrichmentSummary.ContactBlock block = new EnrichmentSummary.ContactBlock();
            block.type = rows[i].getContactType();
            block.value = rows[i].getValueNormalized();
            block.scope = rows[i].getScope();
            out[i] = block;
        }
        return out;
    }

    /** Price block from item rows (items win over menus.txt ranges, D-17). */
    private EnrichmentSummary.PriceBlock priceFor(String restaurantId) {
        EnrichmentSummary.PriceBlock block = new EnrichmentSummary.PriceBlock();
        MenuItem[] items = itemsFor(restaurantId);
        PriceProfile profile = profileFor(restaurantId);
        if (profile != null) {
            block.completeness = profile.getPriceCompleteness();
            block.taxMode = profile.getTaxMode();
            block.taxKnown = !PriceProfile.MODE_UNKNOWN.equals(profile.getTaxMode());
            block.serviceChargeMode = profile.getServiceChargeMode();
            block.serviceChargePct = PriceProfile.MODE_EXCLUDED.equals(profile.getServiceChargeMode())
                    ? profile.getServiceChargePct() : null;
            block.taxPct = PriceProfile.MODE_EXCLUDED.equals(profile.getTaxMode()) ? profile.getTaxPct() : null;
            block.chargeCertainty = profile.getChargeCertainty();
            block.finalBillMayBeHigher = !PriceProfile.CERTAINTY_FULLY_KNOWN.equals(block.chargeCertainty);
            block.payableLabel = PriceProfile.CERTAINTY_FULLY_KNOWN.equals(block.chargeCertainty)
                    ? "Estimated payable price" : PriceProfile.CERTAINTY_PARTIAL.equals(block.chargeCertainty)
                    ? "Price including known charges" : null;
            block.chargeNote = chargePart(profile.getServiceChargeMode(), profile.getServiceChargePct(), true)
                    + "; " + chargePart(profile.getTaxMode(), profile.getTaxPct(), false);
            if (PriceProfile.CERTAINTY_PARTIAL.equals(block.chargeCertainty))
                block.chargeNote += "; final bill may be higher";
        }
        if (profile != null && profile.chargesConfirmed()) block.chargeStatus = "CONFIRMED";
        if (data.stats.hasPriceConflict(restaurantId)) {
            block.reviewFlag = "PRICE_CONFLICT";
            block.bands = new String[] {PriceBandClassifier.BAND_PX};
            return block;
        }
        if (items.length == 0) {
            for (int i = 0; i < data.rangeCount; i++) {
                EnrichmentFileManager.MenuRange range = data.ranges[i];
                if (restaurantId.equals(range.restaurantId) && "MEAL".equals(range.priceBasis)) {
                    block.bands = PriceBandClassifier.bandsForRange(range.minSen, range.maxSen);
                    block.minRM = range.minSen / 100.0;
                    block.maxRM = range.maxSen / 100.0;
                    payableRange(block, profile, range.minSen, range.maxSen);
                    block.sourceType = range.sourceType;
                    block.checkedAt = range.checkedAt;
                    return block;
                }
            }
            block.bands = new String[] {PriceBandClassifier.BAND_PX};
            return block;
        }
        int[] range = PriceBandClassifier.listedRange(items, items.length);
        block.bands = PriceBandClassifier.bandsForRange(range[0], range[1]);
        if (range[0] > 0) {
            block.minRM = range[0] / 100.0;
            block.maxRM = range[1] / 100.0;
            payableRange(block, profile, range[0], range[1]);
            for (MenuItem item : items) {
                if (item.isEligibleForBands() && item.getPriceSen() == range[0]) {
                    block.sourceType = item.getSourceType();
                    block.checkedAt = item.getCheckedAt();
                    break;
                }
            }
        }
        return block;
    }

    /**
     * Calculate display estimates from the same listed endpoints used for price bands.
     * Precondition: endpoints are positive listed sen; profile is loaded evidence or null.
     * Postcondition: listed fields unchanged; payable remains null without known charges.
     */
    private static void payableRange(EnrichmentSummary.PriceBlock block, PriceProfile profile,
                                     int minSen, int maxSen) {
        if (profile == null || PriceProfile.CERTAINTY_UNKNOWN.equals(block.chargeCertainty)) return;
        block.payableMinRM = PriceCalculator.payableSen(minSen, profile.getServiceChargeMode(),
                profile.getServiceChargePct(), profile.getTaxMode(), profile.getTaxPct()) / 100.0;
        block.payableMaxRM = PriceCalculator.payableSen(maxSen, profile.getServiceChargeMode(),
                profile.getServiceChargePct(), profile.getTaxMode(), profile.getTaxPct()) / 100.0;
    }

    /** One charge's wording; added charges must never be described as already included. */
    private static String chargePart(String mode, double pct, boolean service) {
        String subject = service ? "Service charge" : "Tax";
        String lower = service ? "service charge" : "tax";
        return switch (mode) {
            case PriceProfile.MODE_EXCLUDED -> java.math.BigDecimal.valueOf(pct).stripTrailingZeros().toPlainString()
                    + "% " + lower + " added to listed price";
            case PriceProfile.MODE_INCLUDED -> subject + " already included in menu price";
            case PriceProfile.MODE_ABSENT_VERIFIED -> "No " + lower + " (verified)";
            default -> subject + " not confirmed";
        };
    }

    /** Only files accepted by a hosting manifest can be served over HTTP. */
    public boolean allowsHosting(String path) {
        for (int i = 0; i < data.menuAssetCount; i++) {
            MenuAsset page = data.menuAssets[i];
            if (MenuAsset.DISPLAY_HOSTED.equals(page.getDisplayMode()) && path.equals(page.getPath())) return true;
        }
        for (int i = 0; i < data.photoCount; i++) {
            if (path.equals(data.photos[i].getPath())) return true;
        }
        return false;
    }

    /** Returns the outlet's accepted price profile, if one exists. */
    public PriceProfile profileFor(String restaurantId) {
        for (int i = 0; i < data.profileCount; i++) {
            if (data.profiles[i].getRestaurantId().equals(restaurantId)) {
                return data.profiles[i];
            }
        }
        return null;
    }

    /** Returns accepted named price ranges for this outlet, in file order. */
    public EnrichmentFileManager.MenuRange[] rangeFor(String restaurantId) {
        EnrichmentFileManager.MenuRange[] buffer = new EnrichmentFileManager.MenuRange[data.rangeCount];
        int count = 0;
        for (int i = 0; i < data.rangeCount; i++) {
            if (restaurantId.equals(data.ranges[i].restaurantId)) {
                buffer[count++] = data.ranges[i];
            }
        }
        EnrichmentFileManager.MenuRange[] result = new EnrichmentFileManager.MenuRange[count];
        System.arraycopy(buffer, 0, result, 0, count);
        return result;
    }

    // ---- typed row filters (one small loop per model; no generics over
    // arrays of objects, which cannot be cast back safely) ----

    private HalalEvidence[] halalRowsFor(String restaurantId) {
        HalalEvidence[] tmp = new HalalEvidence[data.halalCount];
        int n = 0;
        for (int i = 0; i < data.halalCount; i++) {
            if (data.halal[i].getRestaurantId().equals(restaurantId)) {
                tmp[n++] = data.halal[i];
            }
        }
        HalalEvidence[] out = new HalalEvidence[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private MenuAsset[] menuAssetsFor(String restaurantId) {
        MenuAsset[] tmp = new MenuAsset[data.menuAssetCount];
        int n = 0;
        for (int i = 0; i < data.menuAssetCount; i++) {
            if (data.menuAssets[i].getRestaurantId().equals(restaurantId)) {
                tmp[n++] = data.menuAssets[i];
            }
        }
        MenuAsset[] out = new MenuAsset[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private StorefrontPhoto[] photosFor(String restaurantId) {
        StorefrontPhoto[] tmp = new StorefrontPhoto[data.photoCount];
        int n = 0;
        for (int i = 0; i < data.photoCount; i++) {
            if (data.photos[i].getRestaurantId().equals(restaurantId)) {
                tmp[n++] = data.photos[i];
            }
        }
        StorefrontPhoto[] out = new StorefrontPhoto[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private RestaurantContact[] contactsRowsFor(String restaurantId) {
        RestaurantContact[] tmp = new RestaurantContact[data.contactCount];
        int n = 0;
        for (int i = 0; i < data.contactCount; i++) {
            if (data.contacts[i].getRestaurantId().equals(restaurantId)) {
                tmp[n++] = data.contacts[i];
            }
        }
        RestaurantContact[] out = new RestaurantContact[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    /** Returns accepted item evidence for the permanent restaurant ID. */
    public MenuItem[] itemsFor(String restaurantId) {
        MenuItem[] tmp = new MenuItem[data.itemCount];
        int n = 0;
        for (int i = 0; i < data.itemCount; i++) {
            if (data.items[i].getRestaurantId().equals(restaurantId)) {
                tmp[n++] = data.items[i];
            }
        }
        MenuItem[] out = new MenuItem[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }
}
