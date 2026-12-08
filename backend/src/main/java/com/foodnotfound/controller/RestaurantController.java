package com.foodnotfound.controller;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.NotFoundException;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.RestaurantManager.SearchCriteria;
import com.foodnotfound.service.RestaurantManager.SearchResult;
import com.foodnotfound.service.ReviewManager;
import java.util.Arrays;
import org.springframework.web.bind.annotation.*;

/**
 * Off-campus restaurant discovery (within 10 km of UM).
 * GET /api/restaurants (optional filters), GET /cuisines, POST /search, GET /{id} with student review stats.
 */
@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {
    private final RestaurantManager manager;
    private final ReviewManager reviews;

    public RestaurantController(RestaurantManager manager, ReviewManager reviews) {
        this.manager = manager;
        this.reviews = reviews;
    }

    /**
     * Search body. Accepts the team contract fields (keyword, cuisines, minPriceRM, maxPriceRM, ...)
     * and the older Member 4 names (query, cuisine, minBudget) so both frontends keep working.
     */
    public record SearchRequest(String keyword, String query, Double radiusKm, String[] cuisines, String cuisine,
                                Double maxBudget, Double minBudget, Double minimumRating, Double minPriceRM,
                                Double maxPriceRM, Boolean maxPriceExclusive, String area, Boolean halalOnly) {
        SearchCriteria toCriteria() {
            String text = keyword != null && !keyword.isBlank() ? keyword : query;
            String[] tags = cuisines != null && cuisines.length > 0 ? cuisines
                    : cuisine != null && !cuisine.isBlank() ? new String[] {cuisine.strip()} : null;
            Double low = minPriceRM != null ? minPriceRM : minBudget;
            return new SearchCriteria(text, radiusKm, tags, maxBudget, minimumRating, low, maxPriceRM,
                    Boolean.TRUE.equals(maxPriceExclusive), area, Boolean.TRUE.equals(halalOnly));
        }
    }

    /** A restaurant plus the students' own review stats. */
    public record RestaurantDetail(@JsonUnwrapped Restaurant restaurant, double internalAverageRating,
                                   int internalReviewCount, Review[] reviews) {}

    @GetMapping
    public Restaurant[] list(@RequestParam(required = false) String cuisine,
                             @RequestParam(required = false) Double minBudget,
                             @RequestParam(required = false) Double maxBudget,
                             @RequestParam(required = false) Double minimumRating,
                             @RequestParam(required = false) Double radiusKm,
                             @RequestParam(required = false) String query,
                             @RequestParam(required = false) String q,
                             @RequestParam(required = false) String area,
                             @RequestParam(required = false) Boolean halalOnly,
                             @RequestParam(required = false) Integer limit) {
        Restaurant[] rows;
        if (cuisine == null && minBudget == null && maxBudget == null && minimumRating == null
                && radiusKm == null && blank(query) && blank(q) && blank(area) && !Boolean.TRUE.equals(halalOnly)) {
            rows = manager.getAll();
        } else {
            var request = new SearchRequest(null, blank(query) ? q : query, radiusKm, null, cuisine,
                    maxBudget, minBudget, minimumRating, null, null, null, area, halalOnly);
            RestaurantManager.Match[] matches = manager.search(request.toCriteria()).exactMatches();
            rows = new Restaurant[matches.length]; // a plain loop into an array (no streams)
            for (int i = 0; i < matches.length; i++) rows[i] = matches[i].restaurant();
        }
        return limit == null ? rows : Arrays.copyOf(rows, Math.max(0, Math.min(limit, rows.length)));
    }

    @GetMapping("/cuisines")
    public String[] cuisines() { return manager.cuisines(); }

    @PostMapping("/search")
    public SearchResult search(@RequestBody(required = false) SearchRequest body) {
        SearchRequest request = body != null ? body
                : new SearchRequest(null, null, null, null, null, null, null, null, null, null, null, null, null);
        return manager.search(request.toCriteria());
    }

    @GetMapping("/{id}")
    public RestaurantDetail details(@PathVariable String id) {
        Restaurant r = manager.getById(id);
        if (r == null) throw new NotFoundException("NOT_FOUND", "Restaurant not found");
        Review[] revs = reviews.getByRestaurant(r.getId());
        return new RestaurantDetail(r, reviews.averageRatingFor(r.getId()), revs.length, revs);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
