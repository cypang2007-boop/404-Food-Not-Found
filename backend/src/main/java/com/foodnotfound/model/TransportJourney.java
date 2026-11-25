package com.foodnotfound.model;
import java.util.List;
public class TransportJourney {
 private String origin, destination, summary, directionsUrl;
 private List<String> steps;
 public String getOrigin(){return origin;} public void setOrigin(String v){origin=v;}
 public String getDestination(){return destination;} public void setDestination(String v){destination=v;}
 public String getSummary(){return summary;} public void setSummary(String v){summary=v;}
 public String getDirectionsUrl(){return directionsUrl;} public void setDirectionsUrl(String v){directionsUrl=v;}
 public List<String> getSteps(){return steps;} public void setSteps(List<String> v){steps=v;}
}
