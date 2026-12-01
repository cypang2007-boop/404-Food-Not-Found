package com.foodnotfound.service;
import com.foodnotfound.model.Restaurant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

/**
 * Demo restaurant seed data so the app has something to show while Member 2's real
 * OpenStreetMap pipeline is still in progress (their RestaurantManager loader is a TODO).
 * Off by default; enabled with demo.restaurants=true in config so the team can turn it
 * off the moment real data lands. Every record is clearly labelled DEMO.
 *
 * Distances are honest for the real Kuala Lumpur spots (roughly 3–9 km from UM),
 * prices are typical mains, ratings are illustrative and labelled as DEMO.
 */
@Component
@ConditionalOnProperty(name="demo.restaurants", havingValue="true")
public class DemoRestaurantSeeder {
 private final RestaurantManager restaurants;

 public DemoRestaurantSeeder(RestaurantManager restaurants) { this.restaurants=restaurants; }

 @PostConstruct
 public void seed() {
  seed("D01","Nasi Lemak Wanja (DEMO)","Petaling Jaya SS2","malaysian",3.1622,101.6175,8,4.4,"demo");
  seed("D02","SS2 Mee Jawa (DEMO)","Petaling Jaya SS2","malaysian",3.1618,101.6188,7,4.1,"demo");
  seed("D03","Thai Thara (DEMO)","Section 17 PJ","thai",3.1360,101.6370,15,4.3,"demo");
  seed("D04","Somtam Bangsar (DEMO)","Bangsar","thai",3.1288,101.6780,18,4.2,"demo");
  seed("D05","Sushi Mentai Mid Valley (DEMO)","Mid Valley City","japanese",3.1180,101.6780,20,4.0,"demo");
  seed("D06","Ichiban Ramen Bangsar (DEMO)","Bangsar","japanese",3.1300,101.6740,28,4.5,"demo");
  seed("D07","Korean BBQ Damansara (DEMO)","Damansara Utama","korean",3.1370,101.6580,35,4.3,"demo");
  seed("D08","Hanok Korean Bangsar (DEMO)","Bangsar","korean",3.1295,101.6760,32,4.4,"demo");
  seed("D09","Banana Leaf Bangsar (DEMO)","Bangsar","indian",3.1270,101.6750,12,4.2,"demo");
  seed("D10","Ananda Briyani Brickfields (DEMO)","Brickfields","indian",3.1290,101.6870,10,4.1,"demo");
  seed("D11","Mamak 24 Jam KK8 Area (DEMO)","Jalan Kerinchi","malaysian",3.1070,101.6720,5,3.9,"demo");
  seed("D12","Western Grill Mid Valley (DEMO)","Mid Valley City","western",3.1185,101.6770,30,3.8,"demo");
  seed("D13","Burger Giler PJ (DEMO)","Section 14 PJ","western",3.1290,101.6420,14,4.0,"demo");
  seed("D14","Viet Pho Bangsar South (DEMO)","Bangsar South","vietnamese",3.1190,101.6680,16,4.2,"demo");
  seed("D15","Champion Chicken Rice TTDI (DEMO)","Taman Tun Dr Ismail","chinese",3.1470,101.6320,12,4.3,"demo");
 }

 private void seed(String id, String name, String area, String cuisine, double lat, double lon, double price, double rating, String source) {
  Restaurant r = new Restaurant();
  r.setId(id); r.setName(name); r.setAddress(area+", Kuala Lumpur");
  r.setCuisine(cuisine); r.setLatitude(lat); r.setLongitude(lon);
  r.setPriceLevel(price); r.setExternalRating(rating); r.setExternalRatingSource(source+" (demo data)");
  r.setMapUrl("https://www.google.com/maps/search/?api=1&query="+name.replace(" ","+"));
  restaurants.add(r);
 }
}
