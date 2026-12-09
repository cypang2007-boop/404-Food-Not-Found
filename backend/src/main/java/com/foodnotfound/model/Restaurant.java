package com.foodnotfound.model;
/**
 * One off-campus restaurant from the shared dataset: its permanent id, name, address, cuisine, position,
 * price level, rating, halal evidence and the other facts the Food page shows. Loaded from restaurants.txt.
 */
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

 /** Legacy status, with null for an outlet with no resolved evidence or tag. */
 private String halal;
 private String halalBasis = "";
 public String getHalal(){return halal;} public void setHalal(String v){halal=v;}
 public String getHalalBasis(){return halalBasis;} public void setHalalBasis(String v){halalBasis=v;}

 @com.fasterxml.jackson.annotation.JsonUnwrapped
 public DatasetDetails getDatasetDetails() { return datasetDetails; }
 public void setDatasetDetails(DatasetDetails details) { datasetDetails = details; }
 private DatasetDetails datasetDetails;
 @com.fasterxml.jackson.annotation.JsonIgnore
 public String[] getCuisines() {
  if (datasetDetails != null) return datasetDetails.cuisines();
  return cuisine == null || cuisine.isBlank() ? new String[0] : new String[] {cuisine};
 }
 @com.fasterxml.jackson.annotation.JsonIgnore
 public String getStatus() { return datasetDetails == null ? null : datasetDetails.status(); }
 @com.fasterxml.jackson.annotation.JsonIgnore
 public Double getDistanceKm() { return datasetDetails == null ? null : datasetDetails.distanceKm(); }
 @com.fasterxml.jackson.annotation.JsonIgnore
 public Double getMinPriceRM() { return datasetDetails == null ? null : datasetDetails.minPriceRM(); }
 @com.fasterxml.jackson.annotation.JsonIgnore
 public Double getMaxPriceRM() { return datasetDetails == null ? null : datasetDetails.maxPriceRM(); }
 @com.fasterxml.jackson.annotation.JsonIgnore
 public String getZoneName() { return datasetDetails == null ? null : datasetDetails.zoneName(); }
 public String getDestinationArea() { return getZoneName(); }

 public record DatasetDetails(String[] cuisines, String rawCuisine, Double distanceKm, String osmType,
                              String osmId, String brand, String establishmentType, String openingHours,
                              String website, String status, Double minPriceRM, Double maxPriceRM, String priceBasis,
                              String priceSource, String priceCheckedAt, String priceConfidence, String priceStatus,
                              String priceMatchType, String priceSourceRestaurantId, String zoneId, String zoneName,
                              String clusterId, String photoUrl, String photoAttribution, String photoType, String zoneAssignmentMethod, String zoneStatus, String photoSource,
                              String photoCheckedAt, String photoLicenseUrl, String priceEvidenceNotes, String source) {}
}
