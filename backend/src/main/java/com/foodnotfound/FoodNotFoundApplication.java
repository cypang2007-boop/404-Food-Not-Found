package com.foodnotfound;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
/**
 * Starts the 404 Food Not Found web backend (Spring Boot): the REST API for the Food, Rides, Plan, Social and
 * Saved pages. Settings come from application.properties, and local keys from backend/config.txt.
 * The text-menu version for the terminal is console.CarpoolConsoleApp.
 */
@SpringBootApplication
public class FoodNotFoundApplication {
 public static void main(String[] args) { SpringApplication.run(FoodNotFoundApplication.class, args); }
}
