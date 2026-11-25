package com.foodnotfound.controller;
import com.foodnotfound.model.CarpoolRequest;
import com.foodnotfound.service.CarpoolManager;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/carpools")
public class CarpoolController {
 private final CarpoolManager manager;
 public CarpoolController(CarpoolManager m){manager=m;}
 @PostMapping public CarpoolRequest create(@RequestBody CarpoolRequest r){return manager.create(r);}
 @GetMapping public CarpoolRequest[] getOpen(){return manager.getOpenRequests();}
 // TODO Member 4: matches, join, leave, members and temporary messages.
}
