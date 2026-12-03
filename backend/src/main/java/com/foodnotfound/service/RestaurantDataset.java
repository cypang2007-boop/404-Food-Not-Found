package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

final class RestaurantDataset {
    private RestaurantDataset() {}

    static Restaurant[] load() {
        var stream = RestaurantDataset.class.getResourceAsStream("/restaurant-data/restaurants.txt");
        if (stream == null) throw new IllegalStateException("Missing restaurant dataset");
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return reader.lines().filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .skip(1).map(RestaurantDataset::parse).toArray(Restaurant[]::new);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read restaurant dataset", e);
        }
    }

    private static Restaurant parse(String line) {
        String[] fields = line.split("\\|", -1);
        if (fields.length != 36) throw new IllegalStateException("Invalid restaurant dataset row " + fields[0]);

        var restaurant = new Restaurant();
        restaurant.setId(fields[0]);
        restaurant.setName(fields[1]);
        restaurant.setAddress(optional(fields[2]));
        String[] cuisines = fields[3].isBlank() ? new String[0]
                : fields[3].replace("\\s", " ").split("\\s*;\\s*");
        restaurant.setCuisine(cuisines.length == 0 ? null : String.join(", ", cuisines));
        restaurant.setLatitude(Double.parseDouble(fields[5]));
        restaurant.setLongitude(Double.parseDouble(fields[6]));
        restaurant.setMapUrl("https://www.google.com/maps/search/?api=1&query=" + fields[5] + "%2C" + fields[6]);
        restaurant.setDatasetDetails(new Restaurant.DatasetDetails(
                cuisines, optional(fields[4]), Double.parseDouble(fields[7]),
                optional(fields[8]), optional(fields[9]), optional(fields[10]), optional(fields[11]),
                optional(fields[12]), optional(fields[13]), fields[14],
                decimal(fields[15]), decimal(fields[16]), optional(fields[17]), optional(fields[18]),
                optional(fields[19]), optional(fields[20]), optional(fields[21]), optional(fields[22]),
                optional(fields[23]), optional(fields[24]), optional(fields[25]), optional(fields[26]),
                optional(fields[27]), optional(fields[28]), optional(fields[29]),
                optional(fields[30]), optional(fields[31]), optional(fields[32]), optional(fields[33]),
                optional(fields[34]), optional(fields[35]), "OpenStreetMap"));
        return restaurant;
    }

    private static Double decimal(String field) {
        return field.isBlank() ? null : Double.valueOf(field);
    }

    private static String optional(String field) {
        return field.isBlank() ? null : field.replace("\\s", "; ").replace("\\n", "\n");
    }
}
