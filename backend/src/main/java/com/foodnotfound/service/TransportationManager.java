package com.foodnotfound.service;
import com.foodnotfound.model.TransportJourney;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
@Service
public class TransportationManager {
 public TransportJourney directionsFallback(String origin,String destination) {
  TransportJourney j=new TransportJourney(); j.setOrigin(origin); j.setDestination(destination);
  j.setSummary("Public transport guidance (Klang Valley). Live transit data is not configured yet; use the Google Maps link for verified step-by-step directions.");
  java.util.List<String> steps=new java.util.ArrayList<>();
  steps.add("Walk to the nearest bus stop or LRT/MRT station near "+origin+".");
  steps.add("Take the suggested route shown in the Google Maps directions link (bus / LRT / MRT / monorail as applicable).");
  steps.add("Alight at the stop nearest to "+destination+" and walk to the destination.");
  j.setSteps(steps);
  j.setDirectionsUrl("https://www.google.com/maps/dir/?api=1&origin="
   +URLEncoder.encode(origin,StandardCharsets.UTF_8)+"&destination="
   +URLEncoder.encode(destination,StandardCharsets.UTF_8)+"&travelmode=transit");
  return j;
 }
 // TODO Member 3: verified transit data source and supported in-app journey steps.
}
