package com.foodnotfound.exception;

/**
 * Thrown when a restaurantId lookup finds no matching outlet
 * (GET /api/restaurants/{id} miss -> HTTP 404 RESTAURANT_NOT_FOUND).
 */
public class RestaurantNotFoundException extends RuntimeException {

    /**
     * Precondition: restaurantId is the id that was requested.
     * Postcondition: the message names the missing id.
     */
    public RestaurantNotFoundException(String restaurantId) {
        super("No restaurant with id " + restaurantId);
    }
}
