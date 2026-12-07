package com.foodnotfound.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/** Resolves mall IDs against the same catalog served to the Food view. */
@Component
public class MallDirectory {
 public record Mall(String id, String name, String address, double latitude, double longitude) {}

 private final Mall[] malls;

 public MallDirectory(ObjectMapper mapper) throws IOException {
  try (InputStream input = new ClassPathResource("mall-data/malls.json").getInputStream()) {
   JsonNode rows = mapper.readTree(input).path("malls");
   if (!rows.isArray()) throw new IOException("Mall catalog is missing its malls array");
   malls = new Mall[rows.size()];
   for (int i = 0; i < malls.length; i++) {
    JsonNode row = rows.get(i);
    malls[i] = new Mall(row.path("id").asText(), row.path("name").asText(), row.path("address").asText(),
     row.path("latitude").asDouble(), row.path("longitude").asDouble());
   }
  }
 }

 public Mall find(String id) {
  for (Mall mall : malls) if (mall.id().equals(id)) return mall;
  return null;
 }
}
