package com.foodnotfound.service;

import com.foodnotfound.util.JsonText;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Resolves mall IDs against the same catalog served to the Food view. */
@Component
public class MallDirectory {
 public record Mall(String id, String name, String address, double latitude, double longitude) {}

 private final Mall[] malls;

 /**
  * Loads the mall catalog (malls.json, read with our own JsonText). Precondition: the file is on the classpath.
  * Postcondition: every mall loaded, in file order. Throws IOException when the file or its malls array is missing.
  */
 public MallDirectory() throws IOException {
  try (InputStream input = new ClassPathResource("mall-data/malls.json").getInputStream()) {
   JsonText.Value rows = JsonText.parse(new String(input.readAllBytes(), StandardCharsets.UTF_8)).get("malls");
   if (!rows.isArray()) throw new IOException("Mall catalog is missing its malls array");
   malls = new Mall[rows.size()];
   for (int i = 0; i < malls.length; i++) {
    JsonText.Value row = rows.at(i);
    malls[i] = new Mall(row.get("id").text(""), row.get("name").text(""), row.get("address").text(""),
     row.get("latitude").asDouble(0), row.get("longitude").asDouble(0));
   }
  } catch (RuntimeException e) {
   throw new IOException("Mall catalog is not valid JSON: " + e.getMessage());
  }
 }

 public Mall find(String id) {
  for (Mall mall : malls) if (mall.id().equals(id)) return mall;
  return null;
 }
}
