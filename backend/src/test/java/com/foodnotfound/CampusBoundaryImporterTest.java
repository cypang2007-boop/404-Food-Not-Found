package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.pipeline.CampusBoundaryImporter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for CampusBoundaryImporter validation (plan Section 10.3 + owner addition):
 * all four required relations must be present EXACTLY once, and no other relation
 * id may appear — otherwise the importer stops with DatasetException.
 */
class CampusBoundaryImporterTest {

    private static String feature(String relationId) {
        // Minimal overpass-turbo-style Polygon feature for one relation.
        return "  {\n"
             + "    \"type\": \"Feature\",\n"
             + "    \"id\": \"" + relationId + "\",\n"
             + "    \"geometry\": {\n"
             + "      \"type\": \"Polygon\",\n"
             + "      \"coordinates\": [[[101.0, 3.0], [101.02, 3.0], [101.02, 3.02], [101.0, 3.02], [101.0, 3.0]]]\n"
             + "    },\n"
             + "    \"properties\": {\"tags\": {\"name\": \"Test " + relationId + "\"}}\n"
             + "  }";
    }

    private static String geojson(String... features) {
        StringBuilder sb = new StringBuilder("{\n  \"type\": \"FeatureCollection\",\n  \"features\": [\n");
        for (int i = 0; i < features.length; i++) {
            sb.append(features[i]);
            if (i < features.length - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("  ]\n}");
        return sb.toString();
    }

    private Path write(@TempDir Path dir, String content) throws IOException {
        Path p = dir.resolve("compounds_test.geojson");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    private static String[] allFour() {
        return new String[]{
                feature("relation/4046604"),
                feature("relation/14114109"),
                feature("relation/17087779"),
                feature("relation/13327861")
        };
    }

    @Test
    void allFourPresentExactlyOnceSucceeds(@TempDir Path dir) throws IOException {
        Path in = write(dir, geojson(allFour()));
        Path out = dir.resolve("campus_boundary.txt");
        assertDoesNotThrow(() -> CampusBoundaryImporter.importBoundary(in.toString(), out.toString()));
        assertTrue(Files.exists(out), "boundary file written");
        String text = Files.readString(out);
        // Each relation appears as POLYGON with EXCLUDE_ALL policy (name text is
        // whatever the GeoJSON carries; only id + policy are contractual).
        assertTrue(text.contains("POLYGON|relation:4046604|"), "UM polygon line");
        assertTrue(text.contains("EXCLUDE_ALL"));
        assertTrue(text.contains("POLYGON|relation:14114109|"));
        assertTrue(text.contains("POLYGON|relation:17087779|"));
        assertTrue(text.contains("POLYGON|relation:13327861|"));
    }

    @Test
    void missingRelationStopsWithDatasetException(@TempDir Path dir) throws IOException {
        // Only three of the four required relations: must STOP.
        Path in = write(dir, geojson(
                feature("relation/4046604"),
                feature("relation/14114109"),
                feature("relation/17087779")));
        Path out = dir.resolve("campus_boundary.txt");
        DatasetException e = assertThrows(DatasetException.class,
                () -> CampusBoundaryImporter.importBoundary(in.toString(), out.toString()));
        assertTrue(e.getMessage().contains("13327861"), "message names the missing relation");
        assertTrue(!Files.exists(out), "no output file on failure");
    }

    @Test
    void duplicatedRelationStopsWithDatasetException(@TempDir Path dir) throws IOException {
        Path in = write(dir, geojson(
                feature("relation/4046604"),
                feature("relation/4046604"),
                feature("relation/14114109"),
                feature("relation/17087779"),
                feature("relation/13327861")));
        assertThrows(DatasetException.class,
                () -> CampusBoundaryImporter.importBoundary(in.toString(), dir.resolve("b.txt").toString()));
    }

    @Test
    void unknownRelationStopsWithDatasetException(@TempDir Path dir) throws IOException {
        Path in = write(dir, geojson(
                feature("relation/4046604"),
                feature("relation/14114109"),
                feature("relation/17087779"),
                feature("relation/13327861"),
                feature("relation/12345678")));
        DatasetException e = assertThrows(DatasetException.class,
                () -> CampusBoundaryImporter.importBoundary(in.toString(), dir.resolve("b.txt").toString()));
        assertTrue(e.getMessage().contains("12345678"));
    }

    @Test
    void missingFileStopsWithDatasetException(@TempDir Path dir) {
        assertThrows(DatasetException.class,
                () -> CampusBoundaryImporter.importBoundary(dir.resolve("nope.geojson").toString(),
                        dir.resolve("b.txt").toString()));
    }
}
