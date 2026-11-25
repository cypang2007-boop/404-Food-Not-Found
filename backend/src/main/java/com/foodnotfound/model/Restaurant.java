package com.foodnotfound.model;
public class Restaurant {
 private String id, name, address, cuisine, externalRatingSource, mapUrl;
 private double latitude, longitude, priceLevel, externalRating;
 public Restaurant() {}
 public String getId(){return id;} public void setId(String v){id=v;}
 public String getName(){return name;} public void setName(String v){name=v;}
 public String getAddress(){return address;} public void setAddress(String v){address=v;}
 public String getCuisine(){return cuisine;} public void setCuisine(String v){cuisine=v;}
 public double getLatitude(){return latitude;} public void setLatitude(double v){latitude=v;}
 public double getLongitude(){return longitude;} public void setLongitude(double v){longitude=v;}
 public double getPriceLevel(){return priceLevel;} public void setPriceLevel(double v){priceLevel=v;}
 public double getExternalRating(){return externalRating;} public void setExternalRating(double v){externalRating=v;}
 public String getExternalRatingSource(){return externalRatingSource;} public void setExternalRatingSource(String v){externalRatingSource=v;}
 public String getMapUrl(){return mapUrl;} public void setMapUrl(String v){mapUrl=v;}
}
