package com.foodnotfound.service;

import com.foodnotfound.model.HalalEvidence;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.util.AreaDirectory;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * All restaurants in memory (a plain Restaurant[] array + counter) and the Food page's search: filters by
 * cuisine, budget, rating, distance, area and halal, with exact matches first and close alternatives after.
 */
@Service
public class RestaurantManager implements SmartInitializingSingleton {
    private Restaurant[] restaurants;
    private int restaurantCount;
    private final EnrichmentService enrichment;

    /** Loads the bundled data and its OSM fallback for standalone callers. */
    public RestaurantManager() { this(HalalTags.apply(RestaurantDataset.load())); }

    /** Spring uses the same dietary evidence service as the catalog. */
    @Autowired
    public RestaurantManager(EnrichmentService enrichment) {
        this(HalalTags.apply(RestaurantDataset.load()), enrichment);
    }

    /** Starts from the given rows only; unit tests pass an empty array to work with their own fixtures. */
    public RestaurantManager(Restaurant[] initial) {
        this(initial, null);
    }

    private RestaurantManager(Restaurant[] initial, EnrichmentService enrichment) {
        restaurants = Arrays.copyOf(initial, Math.max(16, initial.length));
        restaurantCount = initial.length;
        this.enrichment = enrichment;
    }

    /**
     * Precondition: the catalog has loaded dietary evidence during startup.
     * Postcondition: resolved evidence replaces the bundled tag where available.
     */
    @Override
    public synchronized void afterSingletonsInstantiated() {
        if (enrichment == null) return;
        for (int i = 0; i < restaurantCount; i++) {
            Restaurant restaurant = restaurants[i];
            var halal = enrichment.halalFor(restaurant.getId());
            String basis = switch (halal.status) {
                case HalalEvidence.STATUS_CERTIFIED -> "CERTIFIED";
                case HalalEvidence.STATUS_INDICATED -> "INDICATED";
                case HalalEvidence.STATUS_NON_HALAL -> "NON_HALAL";
                default -> "";
            };
            if (basis.isEmpty()) continue;
            restaurant.setHalal("NON_HALAL".equals(basis) ? "NOT_HALAL" : "HALAL");
            restaurant.setHalalBasis("T3".equals(halal.tier) ? "OSM_TAG" : basis);
        }
    }

    private ModerationDesk desk;
    /** Places an admin hid (closed for good, wrong place…) leave search and lists at once; Details still opens. */
    @Autowired(required = false)
    public void setDesk(ModerationDesk d) { this.desk = d; }

    public synchronized Restaurant[] getAll() {
        Restaurant[] result = new Restaurant[restaurantCount];
        int count = 0;
        for (int i = 0; i < restaurantCount; i++) {
            if (isDiscoverable(restaurants[i]) && (desk == null || !desk.isHidden(restaurants[i].getId())))
                result[count++] = restaurants[i];
        }
        return Arrays.copyOf(result, count);
    }

    public synchronized Restaurant find(String id) {
        for (int i = 0; i < restaurantCount; i++) {
            if (id.equals(restaurants[i].getId())) return restaurants[i];
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant unavailable");
    }

    /** Like {@link #find} but returns null for a blank or unknown id, including rows hidden from discovery. */
    public synchronized Restaurant getById(String id) {
        if (id == null || id.isBlank()) return null;
        String needle = id.strip();
        for (int i = 0; i < restaurantCount; i++) {
            if (needle.equals(restaurants[i].getId())) return restaurants[i];
        }
        return null;
    }

    /** Adds a restaurant, replacing any existing row with the same id. */
    public synchronized void add(Restaurant restaurant) {
        if (restaurant == null) throw new IllegalArgumentException("Restaurant is required");
        for (int i = 0; restaurant.getId() != null && i < restaurantCount; i++) {
            if (restaurant.getId().equals(restaurants[i].getId())) { restaurants[i] = restaurant; return; }
        }
        if (restaurantCount == restaurants.length) {
            restaurants = Arrays.copyOf(restaurants, Math.max(1, restaurantCount * 2));
        }
        restaurants[restaurantCount++] = restaurant;
    }

    public String[] cuisines() {
        Restaurant[] all = getAll();
        int capacity = 0;
        for (Restaurant restaurant : all) capacity += restaurant.getCuisines().length;
        String[] options = new String[capacity];
        int count = 0;
        for (Restaurant restaurant : all) {
            for (String tag : restaurant.getCuisines()) {
                if (!includes(options, count, tag)) options[count++] = tag;
            }
        }
        String[] result = Arrays.copyOf(options, count);
        Arrays.sort(result, String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    public SearchResult search(SearchCriteria criteria) {
        criteria.validate();
        Restaurant[] all = getAll();
        Match[] exact = new Match[all.length], close = new Match[all.length], alternatives = new Match[all.length];
        int exactCount = 0, closeCount = 0, alternativeCount = 0;
        for (Restaurant restaurant : all) {
            if (!inScope(restaurant, criteria)) continue;

            boolean cuisine = matchesCuisine(restaurant, criteria.cuisines());
            Double low = priceLow(restaurant), high = priceHigh(restaurant);
            boolean overlap = criteria.overlaps(low, high);
            boolean maxBudget = criteria.maxBudget() == null || high != null && high <= criteria.maxBudget();
            double rating = restaurant.getExternalRating();
            boolean rated = criteria.minimumRating() == null || rating > 0 && rating >= criteria.minimumRating();
            if (cuisine && overlap && maxBudget && rated) {
                exact[exactCount++] = new Match(restaurant, criteria.partialOverlap(low, high)
                        ? "Only some options may fall within this price range." : null);
                continue;
            }
            StringBuilder reason = new StringBuilder();
            if (!cuisine) reason.append("Cuisine differs from your selection. ");
            if (!overlap || !maxBudget) reason.append(high == null ? "No price listed yet, so your budget can't be checked. " : "Price does not satisfy your budget. ");
            if (!rated) reason.append(rating > 0 ? "Rating is below your minimum. " : "No reviews or ratings yet, so your minimum rating can't be checked. ");
            boolean closeBudget = cuisine && overlap && rated && !maxBudget && high != null
                    && high <= criteria.maxBudget() + 5;
            boolean closeRating = cuisine && overlap && maxBudget && !rated && rating > 0
                    && rating >= criteria.minimumRating() - 0.3;
            var match = new Match(restaurant, reason.toString().trim());
            if (closeBudget || closeRating) close[closeCount++] = match;
            else alternatives[alternativeCount++] = match;
        }
        return new SearchResult(Arrays.copyOf(exact, exactCount),
                Arrays.copyOf(close, exactCount < 3 ? closeCount : 0),
                Arrays.copyOf(alternatives, exactCount < 3 ? alternativeCount : 0));
    }

    private static boolean isDiscoverable(Restaurant restaurant) {
        var details = restaurant.getDatasetDetails();
        if (details == null) return true; // added by hand (tests, demo seeder): no dataset status to check
        if (!"ACTIVE".equals(details.status())
                || !restaurant.getId().equals(details.priceSourceRestaurantId())) return false;
        Double min = details.minPriceRM(), max = details.maxPriceRM();
        return min != null && max != null && Double.isFinite(min) && Double.isFinite(max)
                && min >= 0 && max > 0 && min <= max;
    }

    private static boolean inScope(Restaurant restaurant, SearchCriteria criteria) {
        double radius = criteria.radiusKm() == null ? 10 : criteria.radiusKm();
        Double distance = restaurant.getDistanceKm();
        if (distance == null && restaurant.getDatasetDetails() == null) {
            // Rows added by hand carry no dataset distance or campus screening: do both here.
            if (isCampusOutlet(restaurant)) return false;
            distance = distanceFromUmKm(restaurant);
        }
        if (distance != null && distance > radius) return false;
        if (!inArea(restaurant, criteria.area())) return false;
        // Halal is a hard requirement for exact matches and alternatives.
        if (criteria.halalOnly() && !"HALAL".equals(restaurant.getHalal())) return false;
        if (criteria.keyword() == null || criteria.keyword().isBlank()) return true;
        String text = String.join(" ", value(restaurant.getName()), value(restaurant.getAddress()),
                value(restaurant.getCuisine()), value(restaurant.getZoneName()));
        return text.toLowerCase(Locale.ROOT).contains(criteria.keyword().strip().toLowerCase(Locale.ROOT));
    }

    /** Dataset price range, or the hand-set price level for rows without one. */
    private static Double priceLow(Restaurant r) {
        return r.getMinPriceRM() != null ? r.getMinPriceRM() : r.getPriceLevel() > 0 ? r.getPriceLevel() : null;
    }

    private static Double priceHigh(Restaurant r) {
        return r.getMaxPriceRM() != null ? r.getMaxPriceRM() : r.getPriceLevel() > 0 ? r.getPriceLevel() : null;
    }

    private static final double UM_LAT = 3.1209, UM_LON = 101.6538, CAMPUS_KM = 0.35;

    private static Double distanceFromUmKm(Restaurant r) {
        if (r.getLatitude() == 0 && r.getLongitude() == 0) return null;
        double dLat = Math.toRadians(r.getLatitude() - UM_LAT), dLon = Math.toRadians(r.getLongitude() - UM_LON);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(UM_LAT))
                * Math.cos(Math.toRadians(r.getLatitude())) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static boolean isCampusOutlet(Restaurant r) {
        Double km = distanceFromUmKm(r);
        if (km != null && km < CAMPUS_KM) return true;
        String address = value(r.getAddress()).toLowerCase(Locale.ROOT);
        return address.contains("universiti malaya") || address.contains("university of malaya");
    }

    private static boolean inArea(Restaurant restaurant, String area) {
        if (area == null || area.isBlank()) return true;
        String wanted = area.strip().toLowerCase(Locale.ROOT);
        String zone = value(restaurant.getZoneName()).toLowerCase(Locale.ROOT);
        String address = value(restaurant.getAddress()).toLowerCase(Locale.ROOT);
        if (zone.contains(wanted) || address.contains(wanted)) return true;
        String canonical = AreaDirectory.canonicalName(area.strip());
        String found = AreaDirectory.findInText(value(restaurant.getZoneName()) + " " + value(restaurant.getAddress()));
        return canonical != null && found != null && found.equalsIgnoreCase(canonical);
    }

    private static String value(String text) { return text == null ? "" : text; }

    private static boolean matchesCuisine(Restaurant restaurant, String[] wanted) {
        if (wanted == null || wanted.length == 0) return true;
        for (String tag : restaurant.getCuisines()) {
            if (includes(wanted, wanted.length, tag)) return true;
        }
        return false;
    }

    private static boolean includes(String[] options, int count, String tag) {
        for (int i = 0; i < count; i++) {
            if (options[i] != null && options[i].strip().equalsIgnoreCase(tag)) return true;
        }
        return false;
    }

    public record SearchCriteria(String keyword, Double radiusKm, String[] cuisines, Double maxBudget,
                                 Double minimumRating, Double minPriceRM, Double maxPriceRM, boolean maxPriceExclusive,
                                 String area, boolean halalOnly) {
        public SearchCriteria(String keyword, Double radiusKm, String[] cuisines, Double maxBudget,
                              Double minimumRating, Double minPriceRM, Double maxPriceRM, boolean maxPriceExclusive) {
            this(keyword, radiusKm, cuisines, maxBudget, minimumRating, minPriceRM, maxPriceRM, maxPriceExclusive, null, false);
        }

        public SearchCriteria(String keyword, Double radiusKm, String[] cuisines, Double maxBudget,
                              Double minimumRating, Double minPriceRM, Double maxPriceRM, boolean maxPriceExclusive,
                              String area) {
            this(keyword, radiusKm, cuisines, maxBudget, minimumRating, minPriceRM, maxPriceRM, maxPriceExclusive, area, false);
        }

        void validate() {
            if (outside(radiusKm, 1, 10) || outside(minimumRating, 0, 5)
                    || outside(maxBudget, 0, Double.MAX_VALUE)
                    || outside(minPriceRM, 0, Double.MAX_VALUE) || outside(maxPriceRM, 0, Double.MAX_VALUE)
                    || minPriceRM != null && maxPriceRM != null && minPriceRM > maxPriceRM) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Enter valid numeric filters. The minimum price must not exceed the maximum.");
            }
        }

        private static boolean outside(Double value, double min, double max) {
            return value != null && (!Double.isFinite(value) || value < min || value > max);
        }

        boolean overlaps(Double low, Double high) {
            if (minPriceRM == null && maxPriceRM == null) return true;
            if (low == null || high == null) return false;
            return (minPriceRM == null || high >= minPriceRM)
                    && (maxPriceRM == null || (maxPriceExclusive ? low < maxPriceRM : low <= maxPriceRM));
        }

        boolean partialOverlap(Double low, Double high) {
            return low != null && high != null
                    && (minPriceRM != null && low < minPriceRM
                        || maxPriceRM != null && (maxPriceExclusive ? high >= maxPriceRM : high > maxPriceRM));
        }
    }

    public record Match(@com.fasterxml.jackson.annotation.JsonUnwrapped Restaurant restaurant, String matchExplanation) {}
    public record SearchResult(Match[] exactMatches, Match[] closeMatches, Match[] alternatives) {}
}
