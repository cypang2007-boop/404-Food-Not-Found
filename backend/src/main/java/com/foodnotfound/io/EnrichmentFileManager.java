package com.foodnotfound.io;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Locale;

import com.foodnotfound.model.EnrichmentSummary.LinkBlock;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.model.HalalEvidence;
import com.foodnotfound.model.MenuAsset;
import com.foodnotfound.model.MenuItem;
import com.foodnotfound.model.PriceProfile;
import com.foodnotfound.model.RestaurantContact;
import com.foodnotfound.model.StorefrontPhoto;
import com.foodnotfound.util.TxtCodec;

/**
 * Loads and validates the enrichment files (plan §7 / §14.3), all keyed
 * by the permanent restaurantId. Enrichment files are NEVER written by any
 * exporter (re-export safety); this class is read-only.
 *
 * Validation per file: schema line, header line, field count, orphan
 * restaurantIds (not in the loaded restaurants), duplicate detection where the
 * schema requires uniqueness, and value checks (price ranges, modes, paths).
 * Every rejection is counted; up to 20 orphans are listed in the load report.
 */
public class EnrichmentFileManager {

    private static final int SOCIAL_FILE = 7;
    private static final int DELIVERY_FILE = 8;

    /** Per-file load statistics (visible to /api/dataset/info coverage). */
    public static class EnrichmentStats {
        public int priceItemsLoaded;
        public int priceItemsRejected;
        public int priceProfilesLoaded;
        public int priceProfilesRejected;
        public int halalRowsLoaded;
        public int halalRowsRejected;
        public int menuAssetsLoaded;
        public int menuAssetsRejected;
        public int storefrontPhotosLoaded;
        public int storefrontPhotosRejected;
        public int contactsLoaded;
        public int contactsRejected;
        public int menuRangesLoaded;
        public int menuRangesRejected;
        public int socialRowsLoaded;
        public int socialRowsRejected;
        public int deliveryRowsLoaded;
        public int deliveryRowsRejected;
        public int totalOrphans;
        public int priceConflicts;
        public String[] orphanIds = new String[20];
        public int orphanCount;
        public String[] conflictNotes = new String[20];
        public int conflictCount;
        public int duplicateVariants;
        public int unpriced;
        public String[] halalReviewNotes = new String[0];
        /** File order matches the loader headers. */
        public final String[] files = {"price_items", "price_profile", "dietary_evidence",
                "menu_assets", "storefront_photos", "restaurant_contacts", "menus",
                "social_pages", "delivery_references"};
        public final boolean[] invalidHeader = new boolean[files.length];
        public final int[] rejectedFieldCount = new int[files.length];
        public final int[] orphansByFile = new int[files.length];
        public final int[] conflictsByFile = new int[files.length];
        private String[] conflictIds = new String[20];

        /** Whether any price conflict disqualifies this outlet for budget evaluation. */
        public boolean hasPriceConflict(String id) {
            for (int i = 0; i < conflictCount; i++) {
                if (id.equals(conflictIds[i])) return true;
            }
            return false;
        }

        void addOrphan(String restaurantId) {
            totalOrphans++;
            if (orphanCount < orphanIds.length) {
                orphanIds[orphanCount++] = restaurantId;
            }
        }

        void addConflict(String id, String reason) {
            priceConflicts++;
            if (conflictCount == conflictNotes.length) {
                conflictNotes = java.util.Arrays.copyOf(conflictNotes, conflictCount * 2);
                conflictIds = java.util.Arrays.copyOf(conflictIds, conflictCount * 2);
            }
            conflictIds[conflictCount] = id;
            conflictNotes[conflictCount++] = "PRICE_CONFLICT " + id + ": " + reason;
        }
    }

    /** One parsed menus.txt range row (menus.v2). */
    public static class MenuRange {
        public String restaurantId;
        public String priceBasis;
        public int minSen;
        public int maxSen;
        public String minItemName;
        public String maxItemName;
        public String rangeScope;
        public String sourceType;
        public String sourceRef;
        public String checkedAt;
        public String checkedBy;
    }

    /** One validated outbound link keyed by the outlet's permanent ID. */
    public record OutletLink(String restaurantId, LinkBlock link) {}

    /** Container for everything loaded in one pass. */
    public static class EnrichmentData {
        public MenuItem[] items = new MenuItem[0];
        public int itemCount;
        public PriceProfile[] profiles = new PriceProfile[0];
        public int profileCount;
        public HalalEvidence[] halal = new HalalEvidence[0];
        public int halalCount;
        public MenuAsset[] menuAssets = new MenuAsset[0];
        public int menuAssetCount;
        public StorefrontPhoto[] photos = new StorefrontPhoto[0];
        public int photoCount;
        public RestaurantContact[] contacts = new RestaurantContact[0];
        public int contactCount;
        public MenuRange[] ranges = new MenuRange[0];
        public int rangeCount;
        public OutletLink[] socialPages = new OutletLink[0];
        public OutletLink[] deliveryListings = new OutletLink[0];
        public EnrichmentStats stats = new EnrichmentStats();
    }

    /**
     * Load all enrichment files from the data dir (missing file = empty,
     * not an error: enrichment is optional per file).
     * Precondition: knownIds are the restaurantIds of the loaded restaurants
     * (for orphan detection); mediaDir for path checks.
     * Postcondition: EnrichmentData with per-file counters; no file is written.
     */
    public EnrichmentData loadAll(String dataDir, String mediaDir, String[] knownIds, int knownCount) {
        EnrichmentData data = new EnrichmentData();
        data.items = loadPriceItems(dataDir, knownIds, knownCount, data.stats);
        data.itemCount = data.items.length;
        data.ranges = loadMenuRanges(dataDir, knownIds, knownCount, data.stats);
        data.rangeCount = data.ranges.length;
        data.profiles = loadPriceProfiles(dataDir, knownIds, knownCount, data.stats,
                data.items, data.itemCount, data.ranges);
        data.profileCount = data.profiles.length;
        data.halal = loadDietaryEvidence(dataDir, knownIds, knownCount, data.stats);
        data.halalCount = data.halal.length;
        data.menuAssets = loadMenuAssets(dataDir, mediaDir, knownIds, knownCount, data.stats);
        data.menuAssetCount = data.menuAssets.length;
        data.photos = loadStorefrontPhotos(dataDir, mediaDir, knownIds, knownCount, data.stats);
        data.photoCount = data.photos.length;
        data.contacts = loadContacts(dataDir, knownIds, knownCount, data.stats);
        data.contactCount = data.contacts.length;
        data.socialPages = loadLinks(dataDir, SOCIAL_FILE, "OFFICIAL_SOCIAL_PAGE", knownIds, knownCount, data.stats);
        data.deliveryListings = loadLinks(dataDir, DELIVERY_FILE, "DELIVERY_REFERENCE_ONLY", knownIds, knownCount, data.stats);
        data.stats.socialRowsLoaded = data.socialPages.length;
        data.stats.deliveryRowsLoaded = data.deliveryListings.length;
        data.stats.socialRowsRejected = data.stats.rejectedFieldCount[SOCIAL_FILE] + data.stats.orphansByFile[SOCIAL_FILE];
        data.stats.deliveryRowsRejected = data.stats.rejectedFieldCount[DELIVERY_FILE] + data.stats.orphansByFile[DELIVERY_FILE];
        // Cross-file conflicts: an item priced outside its outlet's range.
        checkItemRangeConflicts(data);
        collectHalalReviews(data, knownIds, knownCount);
        data.stats.conflictNotes = java.util.Arrays.copyOf(data.stats.conflictNotes, data.stats.conflictCount);
        data.stats.orphanIds = java.util.Arrays.copyOf(data.stats.orphanIds, data.stats.orphanCount);
        return data;
    }

    /** Collect review rows at load time, including outlets nobody has opened yet. */
    private static void collectHalalReviews(EnrichmentData data, String[] ids, int count) {
        if (data.halalCount == 0) return;
        com.foodnotfound.service.HalalResolver resolver = new com.foodnotfound.service.HalalResolver(
                java.time.LocalDate.now().toString());
        HalalEvidence[] rows = new HalalEvidence[data.halalCount];
        String[] notes = new String[data.halalCount];
        int written = 0;
        for (int i = 0; i < count; i++) {
            int n = 0;
            for (int j = 0; j < data.halalCount; j++) {
                if (ids[i].equals(data.halal[j].getRestaurantId())) rows[n++] = data.halal[j];
            }
            if (n == 0) continue;
            String[] review = resolver.resolve(rows, n).reviewNotes;
            System.arraycopy(review, 0, notes, written, review.length);
            written += review.length;
        }
        data.stats.halalReviewNotes = java.util.Arrays.copyOf(notes, written);
        data.stats.conflictsByFile[2] = written;
    }

    /** True when the id is one of the loaded restaurants (binary-search-free). */
    private static boolean isKnown(String[] knownIds, int knownCount, String id) {
        for (int i = 0; i < knownCount; i++) {
            if (knownIds[i].equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static final String LINK_HEADER =
            "restaurantId|url|linkCategory|source|checkedAt|branchEvidence|approvalStatement";

    private static final String[] HEADERS = {
        "itemId|restaurantId|dishId|dishName|dishType|mealType|variantLabel|portionClass|portionEvidence|servesPeople|priceSen|isPromo|promoUntil|scope|scopeNote|sourceType|sourceRef|menuAssetId|checkedAt|checkedBy",
        "restaurantId|priceCompleteness|serviceChargeMode|serviceChargePct|taxMode|taxPct|sourceRef|checkedAt|checkedBy|note",
        "evidenceId|restaurantId|halalStatus|sourceType|sourceRef|certificateNo|issuingBody|validUntil|scope|checkedAt|checkedBy|note|originalTag|evidenceStatus|reviewFlag",
        "assetId|restaurantId|menuVersion|pageIndex|pageTotal|assetType|path|sourceType|sourceUrl|permission|displayMode|completeness|branchScope|checkedAt|checkedBy|note",
        "photoId|restaurantId|path|photographer|permission|captureDate|branchVerified|privacyChecked|checkedBy|note",
        "contactId|restaurantId|contactType|valueRaw|valueNormalized|scope|sourceType|sourceRef|checkedAt|checkedBy",
        "restaurantId|priceBasis|minRM|maxRM|minItemName|maxItemName|rangeScope|sourceType|sourceRef|checkedAt|checkedBy",
        LINK_HEADER, LINK_HEADER
    };

    /** Open a UTF-8 file positioned after its verified schema and column names. */
    private static BufferedReader open(String dir, int index, EnrichmentStats stats) throws IOException {
        String name = stats.files[index] + ".txt";
        File file = new File(dir, name);
        if (!file.exists() || !file.canRead()) {
            return null; // enrichment file absent = empty, fine
        }
        BufferedReader reader = new BufferedReader(new FileReader(file, java.nio.charset.StandardCharsets.UTF_8));
        try {
            String schema = reader.readLine();
            String prefix = "#schema=" + stats.files[index] + (index == 6 ? ".v2" : ".v1") + "|source=";
            if (schema != null && schema.startsWith(prefix) && HEADERS[index].equals(reader.readLine())) {
                return reader;
            }
            stats.invalidHeader[index] = true;
            reader.close();
            return null;
        } catch (IOException error) {
            reader.close();
            throw error;
        }
    }

    /**
     * Precondition: index selects an outbound link file and knownIds contains the loaded outlets.
     * Postcondition: returned rows are valid and unique by outlet and URL, in file order.
     */
    private OutletLink[] loadLinks(String dir, int index, String category, String[] knownIds, int knownCount,
                                    EnrichmentStats stats) {
        OutletLink[] links = new OutletLink[64];
        int count = 0;
        try (BufferedReader reader = open(dir, index, stats)) {
            if (reader == null) return new OutletLink[0];
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                String[] fields = line.split("\\|", -1);
                if (fields.length != 7 || !category.equals(fields[2]) || fields[0].isBlank()) {
                    stats.rejectedFieldCount[index]++;
                    continue;
                }
                String id = TxtCodec.unescape(fields[0]);
                String url = TxtCodec.unescape(fields[1]).strip();
                String host = webHost(url);
                if (host.isEmpty()) {
                    stats.rejectedFieldCount[index]++;
                    continue;
                }
                if (!isKnown(knownIds, knownCount, id)) {
                    stats.orphansByFile[index]++;
                    stats.addOrphan(id);
                    continue;
                }
                if (containsLink(links, count, id, url)) continue;
                if (count == links.length) links = Arrays.copyOf(links, count * 2);
                links[count++] = new OutletLink(id, new LinkBlock(url, platform(host, index)));
            }
        } catch (IOException error) {
            throw new DatasetException("Cannot read " + stats.files[index] + ".txt", error);
        }
        return Arrays.copyOf(links, count);
    }

    private static boolean containsLink(OutletLink[] links, int count, String id, String url) {
        for (int i = 0; i < count; i++) {
            if (id.equals(links[i].restaurantId()) && url.equals(links[i].link().url())) return true;
        }
        return false;
    }

    private static String webHost(String url) {
        try {
            URI uri = new URI(url);
            if (uri.getHost() != null && uri.getRawUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
            }
        } catch (URISyntaxException invalid) {
            return "";
        }
        return "";
    }

    private static String platform(String host, int index) {
        if (index == SOCIAL_FILE) {
            if (onDomain(host, "facebook.com") || onDomain(host, "fb.com") || onDomain(host, "fb.me")) return "FACEBOOK";
            if (onDomain(host, "instagram.com")) return "INSTAGRAM";
            if (onDomain(host, "tiktok.com")) return "TIKTOK";
        } else {
            if (onDomain(host, "foodpanda.my") || onDomain(host, "foodpanda.com")) return "FOODPANDA";
            if (onDomain(host, "grab.com")) return "GRAB";
        }
        return "OTHER";
    }

    private static boolean onDomain(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    // ---------- price_items.txt (20 columns) ----------

    private MenuItem[] loadPriceItems(String dir, String[] knownIds, int knownCount,
                                       EnrichmentStats stats) {
        MenuItem[] out = new MenuItem[64];
        int count = 0;
        try (BufferedReader r = open(dir, 0, stats)) {
            if (r == null) {
                return new MenuItem[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 20) {
                    stats.rejectedFieldCount[0]++;
                    stats.priceItemsRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[1]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.priceItemsRejected++;
                    stats.orphansByFile[0]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                int priceSen;
                try {
                    priceSen = Integer.parseInt(f[10].trim());
                } catch (NumberFormatException e) {
                    if (f[10].isBlank()) stats.unpriced++;
                    stats.priceItemsRejected++; // missing/non-integer price
                    continue;
                }
                if (priceSen <= 0 || priceSen > 200000) {
                    stats.priceItemsRejected++; // zero/negative/> RM2000
                    continue;
                }
                String dishId = TxtCodec.unescape(f[2]);
                String variantLabel = TxtCodec.unescape(f[6]);
                // Duplicate (dishId, variantLabel) -> reject the second row.
                boolean dup = false;
                for (int i = 0; i < count && !dup; i++) {
                    if (out[i].getDishId().equals(dishId)
                            && out[i].getVariantLabel().equals(variantLabel)) {
                        dup = true;
                        // Disagreeing prices on a duplicate -> PRICE_CONFLICT.
                        if (out[i].getPriceSen() != priceSen) {
                            stats.conflictsByFile[0]++;
                            stats.addConflict(restaurantId, dishId + "/" + variantLabel);
                        }
                    }
                }
                if (dup) {
                    stats.priceItemsRejected++;
                    stats.duplicateVariants++;
                    continue;
                }
                boolean promo = "Y".equalsIgnoreCase(f[11]) || "true".equalsIgnoreCase(f[11]);
                if ((!promo && !"N".equalsIgnoreCase(f[11]) && !"false".equalsIgnoreCase(f[11]))
                        || dishId.isBlank()) {
                    stats.priceItemsRejected++;
                    continue;
                }
                MenuItem item = new MenuItem(
                        TxtCodec.unescape(f[0]), restaurantId, dishId,
                        TxtCodec.unescape(f[3]), TxtCodec.unescape(f[4]),
                        TxtCodec.unescape(f[5]), variantLabel,
                        TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]),
                        TxtCodec.unescape(f[9]), priceSen,
                        promo,
                        TxtCodec.unescape(f[12]), TxtCodec.unescape(f[13]),
                        TxtCodec.unescape(f[14]), TxtCodec.unescape(f[15]),
                        TxtCodec.unescape(f[16]), TxtCodec.unescape(f[17]),
                        TxtCodec.unescape(f[18]), TxtCodec.unescape(f[19]));
                if (count == out.length) {
                    MenuItem[] bigger = new MenuItem[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = item;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read price_items.txt", e);
        }
        stats.priceItemsLoaded = count;
        MenuItem[] result = new MenuItem[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    // ---------- price_profile.txt (10 columns) ----------

    private PriceProfile[] loadPriceProfiles(String dir, String[] knownIds, int knownCount,
                                             EnrichmentStats stats, MenuItem[] items, int itemCount, MenuRange[] ranges) {
        PriceProfile[] out = new PriceProfile[64];
        int count = 0;
        try (BufferedReader r = open(dir, 1, stats)) {
            if (r == null) {
                return new PriceProfile[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 10) {
                    stats.rejectedFieldCount[1]++;
                    stats.priceProfilesRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[0]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.priceProfilesRejected++;
                    stats.orphansByFile[1]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                String completeness = TxtCodec.unescape(f[1]);
                String svcMode = TxtCodec.unescape(f[2]);
                String taxMode = TxtCodec.unescape(f[4]);
                int svcPct = f[3].isEmpty() ? 0 : parsePct(f[3]);
                int taxPct = f[5].isEmpty() ? 0 : parsePct(f[5]);
                if (!validCharge(svcMode, f[3], svcPct) || !validCharge(taxMode, f[5], taxPct)
                        || !isValidCompleteness(completeness, restaurantId, items, itemCount, ranges, ranges.length)) {
                    stats.priceProfilesRejected++;
                    continue;
                }
                if (count == out.length) {
                    PriceProfile[] bigger = new PriceProfile[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = new PriceProfile(restaurantId, completeness, svcMode, svcPct,
                        taxMode, taxPct, TxtCodec.unescape(f[6]), TxtCodec.unescape(f[7]),
                        TxtCodec.unescape(f[8]), TxtCodec.unescape(f[9]));
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read price_profile.txt", e);
        }
        stats.priceProfilesLoaded = count;
        PriceProfile[] result = new PriceProfile[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    /** COMPLETE/PARTIAL need item rows; RANGE_ONLY needs a menus.txt row. */
    private static boolean isValidCompleteness(String completeness, String restaurantId,
                                                MenuItem[] items, int itemCount,
                                                MenuRange[] ranges, int rangeCount) {
        if (PriceProfile.COMPLETENESS_COMPLETE.equals(completeness)
                || PriceProfile.COMPLETENESS_PARTIAL.equals(completeness)) {
            return hasItemRows(items, itemCount, restaurantId);
        }
        if (PriceProfile.COMPLETENESS_RANGE_ONLY.equals(completeness)) {
            return hasRangeRows(ranges, rangeCount, restaurantId);
        }
        return false; // unknown completeness value
    }

    private static boolean hasItemRows(MenuItem[] items, int itemCount, String restaurantId) {
        for (int i = 0; i < itemCount; i++) {
            if (items[i].getRestaurantId().equals(restaurantId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasRangeRows(MenuRange[] ranges, int rangeCount, String restaurantId) {
        for (int i = 0; i < rangeCount; i++) {
            if (ranges[i].restaurantId.equals(restaurantId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean validCharge(String mode, String raw, int percentage) {
        if (PriceProfile.MODE_EXCLUDED.equals(mode)) return percentage > 0;
        return raw.isEmpty() && (PriceProfile.MODE_INCLUDED.equals(mode)
                || PriceProfile.MODE_UNKNOWN.equals(mode) || PriceProfile.MODE_ABSENT_VERIFIED.equals(mode));
    }

    private static int parsePct(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return -1; // rejected by the caller
        }
    }

    // ---------- dietary_evidence.txt (15 columns) ----------

    private HalalEvidence[] loadDietaryEvidence(String dir, String[] knownIds, int knownCount,
                                                EnrichmentStats stats) {
        HalalEvidence[] out = new HalalEvidence[64];
        int count = 0;
        try (BufferedReader r = open(dir, 2, stats)) {
            if (r == null) {
                return new HalalEvidence[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 15) {
                    stats.rejectedFieldCount[2]++;
                    stats.halalRowsRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[1]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.halalRowsRejected++;
                    stats.orphansByFile[2]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                if (count == out.length) {
                    HalalEvidence[] bigger = new HalalEvidence[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = new HalalEvidence(
                        TxtCodec.unescape(f[0]), restaurantId, TxtCodec.unescape(f[2]),
                        TxtCodec.unescape(f[3]), TxtCodec.unescape(f[4]),
                        TxtCodec.unescape(f[5]), TxtCodec.unescape(f[6]),
                        TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]),
                        TxtCodec.unescape(f[9]), TxtCodec.unescape(f[10]),
                        TxtCodec.unescape(f[11]), TxtCodec.unescape(f[12]),
                        TxtCodec.unescape(f[13]), TxtCodec.unescape(f[14]));
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read dietary_evidence.txt", e);
        }
        stats.halalRowsLoaded = count;
        HalalEvidence[] result = new HalalEvidence[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    // ---------- menu_assets.txt (16 columns) ----------

    private MenuAsset[] loadMenuAssets(String dir, String mediaDir, String[] knownIds,
                                       int knownCount, EnrichmentStats stats) {
        MenuAsset[] out = new MenuAsset[64];
        int count = 0;
        try (BufferedReader r = open(dir, 3, stats)) {
            if (r == null) {
                return new MenuAsset[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 16) {
                    stats.rejectedFieldCount[3]++;
                    stats.menuAssetsRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[1]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.menuAssetsRejected++;
                    stats.orphansByFile[3]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                String path = TxtCodec.unescape(f[6]);
                String permission = TxtCodec.unescape(f[9]);
                String displayMode = TxtCodec.unescape(f[10]);
                // Path rules: relative, inside mediaDir, no "..".
                boolean pathOk = path.isEmpty() || isSafeRelativePath(path);
                boolean fileExists = pathOk && hostedFileExists(mediaDir, path);
                if (!pathOk) {
                    stats.menuAssetsRejected++;
                    continue;
                }
                // Hosting only with a file on disk AND a hosting permission.
                boolean hostingAllowed = fileExists && isHostingPermission(permission);
                if (!MenuAsset.DISPLAY_LINK.equals(displayMode) && !hostingAllowed) {
                    displayMode = MenuAsset.DISPLAY_LINK; // forced, not rejected
                }
                int pageIndex = parseIntOr(f[3], -1);
                int pageTotal = parseIntOr(f[4], -1);
                if (pageIndex < 1 || pageIndex > pageTotal) {
                    stats.menuAssetsRejected++;
                    continue;
                }
                if (count == out.length) {
                    MenuAsset[] bigger = new MenuAsset[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = new MenuAsset(
                        TxtCodec.unescape(f[0]), restaurantId, TxtCodec.unescape(f[2]),
                        pageIndex, pageTotal, TxtCodec.unescape(f[5]), path,
                        TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]), permission,
                        displayMode, TxtCodec.unescape(f[11]), TxtCodec.unescape(f[12]),
                        TxtCodec.unescape(f[13]), TxtCodec.unescape(f[14]),
                        TxtCodec.unescape(f[15]));
            }
            sortByPage(out, new MenuAsset[count], 0, count);
        } catch (IOException e) {
            throw new DatasetException("Cannot read menu_assets.txt", e);
        }
        stats.menuAssetsLoaded = count;
        MenuAsset[] result = new MenuAsset[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    private static boolean hostedFileExists(String mediaDir, String path) throws IOException {
        File root = new File(mediaDir).getCanonicalFile();
        File file = new File(root, path).getCanonicalFile();
        return file.toPath().startsWith(root.toPath()) && file.isFile();
    }

    private static boolean isHostingPermission(String permission) {
        return MenuAsset.PERM_OWNER.equals(permission) || MenuAsset.PERM_TEAM.equals(permission)
                || MenuAsset.PERM_LICENSED.equals(permission);
    }

    /** Relative, no "..", no drive letter / leading slash. */
    private static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        if (path.contains("..")) {
            return false;
        }
        if (path.startsWith("/") || path.startsWith("\\")
                || path.matches("^[A-Za-z]:.*")) {
            return false;
        }
        return true;
    }

    /** Stable merge sort by outlet, version and numeric page index. */
    private static void sortByPage(MenuAsset[] pages, MenuAsset[] buffer, int start, int end) {
        if (end - start < 2) return;
        int mid = start + (end - start) / 2;
        sortByPage(pages, buffer, start, mid);
        sortByPage(pages, buffer, mid, end);
        int left = start, right = mid;
        for (int i = start; i < end; i++) {
            if (right == end || (left < mid && comparePage(pages[left], pages[right]) <= 0)) {
                buffer[i] = pages[left++];
            } else {
                buffer[i] = pages[right++];
            }
        }
        System.arraycopy(buffer, start, pages, start, end - start);
    }

    private static int comparePage(MenuAsset a, MenuAsset b) {
        int result = a.getRestaurantId().compareTo(b.getRestaurantId());
        if (result == 0) result = a.getMenuVersion().compareTo(b.getMenuVersion());
        if (result == 0) result = Integer.compare(a.getPageIndex(), b.getPageIndex());
        return result;
    }

    // ---------- storefront_photos.txt (10 columns) ----------

    private StorefrontPhoto[] loadStorefrontPhotos(String dir, String mediaDir,
                                                   String[] knownIds, int knownCount,
                                                   EnrichmentStats stats) {
        StorefrontPhoto[] out = new StorefrontPhoto[64];
        int count = 0;
        try (BufferedReader r = open(dir, 4, stats)) {
            if (r == null) {
                return new StorefrontPhoto[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 10) {
                    stats.rejectedFieldCount[4]++;
                    stats.storefrontPhotosRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[1]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.storefrontPhotosRejected++;
                    stats.orphansByFile[4]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                String path = TxtCodec.unescape(f[2]);
                if (!isSafeRelativePath(path) || !isHostingPermission(f[4])
                        || !hostedFileExists(mediaDir, path) || !Boolean.parseBoolean(f[6])
                        || !Boolean.parseBoolean(f[7])) {
                    stats.storefrontPhotosRejected++;
                    continue;
                }
                if (count == out.length) {
                    StorefrontPhoto[] bigger = new StorefrontPhoto[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = new StorefrontPhoto(
                        TxtCodec.unescape(f[0]), restaurantId, path,
                        TxtCodec.unescape(f[3]), TxtCodec.unescape(f[4]),
                        TxtCodec.unescape(f[5]), "true".equalsIgnoreCase(TxtCodec.unescape(f[6])),
                        "true".equalsIgnoreCase(TxtCodec.unescape(f[7])),
                        TxtCodec.unescape(f[8]), TxtCodec.unescape(f[9]));
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read storefront_photos.txt", e);
        }
        stats.storefrontPhotosLoaded = count;
        StorefrontPhoto[] result = new StorefrontPhoto[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    // ---------- restaurant_contacts.txt (10 columns) ----------

    private RestaurantContact[] loadContacts(String dir, String[] knownIds, int knownCount,
                                             EnrichmentStats stats) {
        RestaurantContact[] out = new RestaurantContact[64];
        int count = 0;
        try (BufferedReader r = open(dir, 5, stats)) {
            if (r == null) {
                return new RestaurantContact[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 10) {
                    stats.rejectedFieldCount[5]++;
                    stats.contactsRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[1]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.contactsRejected++;
                    stats.orphansByFile[5]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                if (count == out.length) {
                    RestaurantContact[] bigger = new RestaurantContact[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                out[count++] = new RestaurantContact(
                        TxtCodec.unescape(f[0]), restaurantId, TxtCodec.unescape(f[2]),
                        TxtCodec.unescape(f[3]), TxtCodec.unescape(f[4]),
                        TxtCodec.unescape(f[5]), TxtCodec.unescape(f[6]),
                        TxtCodec.unescape(f[7]), TxtCodec.unescape(f[8]),
                        TxtCodec.unescape(f[9]));
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read restaurant_contacts.txt", e);
        }
        stats.contactsLoaded = count;
        RestaurantContact[] result = new RestaurantContact[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    // ---------- menus.txt (menus.v2, 11 columns) ----------

    private MenuRange[] loadMenuRanges(String dir, String[] knownIds, int knownCount,
                                       EnrichmentStats stats) {
        MenuRange[] out = new MenuRange[64];
        int count = 0;
        try (BufferedReader r = open(dir, 6, stats)) {
            if (r == null) {
                return new MenuRange[0];
            }
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String[] f = line.split("\\|", -1);
                if (f.length != 11) {
                    stats.rejectedFieldCount[6]++;
                    stats.menuRangesRejected++;
                    continue;
                }
                String restaurantId = TxtCodec.unescape(f[0]);
                if (!isKnown(knownIds, knownCount, restaurantId)) {
                    stats.menuRangesRejected++;
                    stats.orphansByFile[6]++;
                    stats.addOrphan(restaurantId);
                    continue;
                }
                String minItemName = TxtCodec.unescape(f[4]);
                String maxItemName = TxtCodec.unescape(f[5]);
                if (minItemName.isBlank() || maxItemName.isBlank()
                        || !("COMPLETE_MENU_RANGE".equals(f[6]) || "PARTIAL_ITEMS_RANGE".equals(f[6]))) {
                    stats.menuRangesRejected++; // v2 rule: both names required
                    continue;
                }
                int minSen;
                int maxSen;
                try {
                    minSen = new java.math.BigDecimal(f[2]).movePointRight(2).intValueExact();
                    maxSen = new java.math.BigDecimal(f[3]).movePointRight(2).intValueExact();
                } catch (NumberFormatException | ArithmeticException e) {
                    stats.menuRangesRejected++;
                    continue;
                }
                if (minSen <= 0 || maxSen > 200000 || minSen > maxSen) {
                    stats.menuRangesRejected++;
                    continue;
                }
                if (count == out.length) {
                    MenuRange[] bigger = new MenuRange[out.length * 2];
                    System.arraycopy(out, 0, bigger, 0, out.length);
                    out = bigger;
                }
                MenuRange range = new MenuRange();
                range.restaurantId = restaurantId;
                range.priceBasis = TxtCodec.unescape(f[1]);
                range.minSen = minSen;
                range.maxSen = maxSen;
                range.minItemName = minItemName;
                range.maxItemName = maxItemName;
                range.rangeScope = TxtCodec.unescape(f[6]);
                range.sourceType = TxtCodec.unescape(f[7]);
                range.sourceRef = TxtCodec.unescape(f[8]);
                range.checkedAt = TxtCodec.unescape(f[9]);
                range.checkedBy = TxtCodec.unescape(f[10]);
                out[count++] = range;
            }
        } catch (IOException e) {
            throw new DatasetException("Cannot read menus.txt", e);
        }
        stats.menuRangesLoaded = count;
        MenuRange[] result = new MenuRange[count];
        System.arraycopy(out, 0, result, 0, count);
        return result;
    }

    /** Item price outside the same outlet's range -> PRICE_CONFLICT. */
    private void checkItemRangeConflicts(EnrichmentData data) {
        for (int rr = 0; rr < data.rangeCount; rr++) {
            MenuRange range = data.ranges[rr];
            boolean hasItems = false, minFound = false, maxFound = false, outside = false;
            for (int i = 0; i < data.itemCount; i++) {
                MenuItem item = data.items[i];
                if (!range.restaurantId.equals(item.getRestaurantId())) continue;
                hasItems = true;
                int price = item.getPriceSen();
                outside |= price < range.minSen || price > range.maxSen;
                minFound |= price == range.minSen && range.minItemName.equalsIgnoreCase(item.getDishName());
                maxFound |= price == range.maxSen && range.maxItemName.equalsIgnoreCase(item.getDishName());
            }
            if (hasItems && (outside || !minFound || !maxFound)) {
                data.stats.conflictsByFile[6]++;
                data.stats.addConflict(range.restaurantId, outside ? "item outside range"
                        : "named range item missing or differently priced");
            }
        }
    }

    private static int parseIntOr(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
