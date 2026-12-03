package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.RestaurantManager.SearchCriteria;
import com.foodnotfound.service.RestaurantManager.SearchResult;
import java.util.Arrays;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {
    private final RestaurantManager manager;

    public RestaurantController(RestaurantManager manager) { this.manager = manager; }

    public Restaurant[] getAll() { return manager.getAll(); }

    @GetMapping
    public Restaurant[] list(@RequestParam(required = false) String cuisine,
                               @RequestParam(required = false) Double maxBudget,
                               @RequestParam(required = false) Double minimumRating,
                               @RequestParam(required = false) Integer limit) {
        if (cuisine == null && maxBudget == null && minimumRating == null) {
            var rows = getAll();
            return limit == null ? rows : Arrays.copyOf(rows, Math.max(0, Math.min(limit, rows.length)));
        }
        var criteria = new SearchCriteria(null, null, cuisine == null ? null : new String[] {cuisine},
                maxBudget, minimumRating, null, null, false);
        return Arrays.stream(manager.search(criteria).exactMatches()).map(RestaurantManager.Match::restaurant)
                .toArray(Restaurant[]::new);
    }

    @GetMapping("/cuisines")
    public String[] cuisines() { return manager.cuisines(); }

    @GetMapping("/{id}")
    public Restaurant restaurant(@PathVariable String id) { return manager.find(id); }

    @PostMapping("/search")
    public SearchResult search(@RequestBody SearchCriteria criteria) { return manager.search(criteria); }
}
