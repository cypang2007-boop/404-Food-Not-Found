package com.foodnotfound.controller;
import com.foodnotfound.util.AreaDirectory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/areas — known areas (aliases + neighbours) and UM pickup points for the form datalists. */
@RestController
public class AreaController {
 public record Area(String name, String[] aliases, String[] neighbours) {}
 public record Areas(Area[] areas, String[] pickupPoints) {}

 @GetMapping("/api/areas")
 public Areas areas() {
  String[] names = AreaDirectory.allAreaNames();
  Area[] out = new Area[names.length];
  for(int i=0;i<names.length;i++)
   out[i] = new Area(names[i], AreaDirectory.aliasesOf(names[i]), AreaDirectory.neighboursOf(names[i]));
  return new Areas(out, AreaDirectory.allPickupPoints());
 }
}
