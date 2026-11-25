package com.foodnotfound.controller;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.RestaurantManager;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/restaurants")
public class RestaurantController {
 private final RestaurantManager manager;
 public RestaurantController(RestaurantManager m){manager=m;}
 @GetMapping public Restaurant[] getAll(){return manager.getAll();}
 // TODO Member 2: POST /search, GET /{id}, external rating and filtering endpoints.
}
