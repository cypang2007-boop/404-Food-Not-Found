package com.foodnotfound.service;
import com.foodnotfound.model.TransportJourney;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
@Service
public class TransportationManager {
 public TransportJourney directionsFallback(String origin,String destination) {
  TransportJourney j=new TransportJourney(); j.setOrigin(origin); j.setDestination(destination);
  j.setSummary("Detailed public transport itinerary is not configured yet.");
  j.setDirectionsUrl("https://www.google.com/maps/dir/?api=1&origin="
   +URLEncoder.encode(origin,StandardCharsets.UTF_8)+"&destination="
   +URLEncoder.encode(destination,StandardCharsets.UTF_8)+"&travelmode=transit");
  return j;
 }
 // TODO Member 3: verified transit data source and supported in-app journey steps.
}
