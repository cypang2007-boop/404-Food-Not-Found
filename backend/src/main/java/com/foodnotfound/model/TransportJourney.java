package com.foodnotfound.model;
/**
 * A public-transport answer for one trip: from where to where, a short summary, the steps as plain sentences
 * (a String[] array) and a Google Maps link for live times.
 */
public class TransportJourney {
 private String origin, destination, summary, directionsUrl;
 private String[] steps;
 public String getOrigin(){return origin;} public void setOrigin(String v){origin=v;}
 public String getDestination(){return destination;} public void setDestination(String v){destination=v;}
 public String getSummary(){return summary;} public void setSummary(String v){summary=v;}
 public String getDirectionsUrl(){return directionsUrl;} public void setDirectionsUrl(String v){directionsUrl=v;}
 public String[] getSteps(){return steps;} public void setSteps(String[] v){steps=v;}
}
