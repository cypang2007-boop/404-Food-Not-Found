package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.util.CountJsonParser;
import com.foodnotfound.util.DatasetImporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Phase 2 tests for the count-JSON parser (indexOf/substring only, no JSON
 * library, no network). The sample is the exact shape overpass-api.de returned
 * on 29 Nov 2026: a single "count" element whose tags hold quoted numbers.
 */
class CountJsonParserTest {

    /** Fixed sample copied from a real reply (numbers as strings in tags). */
    private static final String REAL_SHAPE_REPLY =
            "{\n"
            + "  \"version\": 0.6,\n"
            + "  \"generator\": \"Overpass API 0.7.62.11 87bfad18\",\n"
            + "  \"osm3s\": {\n"
            + "    \"timestamp_osm_base\": \"2026-11-29T15:03:56Z\",\n"
            + "    \"copyright\": \"The data included in this document is from www.openstreetmap.org.\"\n"
            + "  },\n"
            + "  \"elements\": [\n"
            + "\n"
            + "{\n"
            + "  \"type\": \"count\",\n"
            + "  \"id\": 0,\n"
            + "  \"tags\": {\n"
            + "    \"nodes\": \"2216\",\n"
            + "    \"ways\": \"181\",\n"
            + "    \"relations\": \"6\",\n"
            + "    \"total\": \"2403\"\n"
            + "  }\n"
            + "}\n"
            + "\n"
            + "  ]\n"
            + "}\n";

    /** Alternative shape with bare numbers, in case the server changes style. */
    private static final String BARE_NUMBER_REPLY =
            "{"
            + "\"osm3s\":{\"timestamp_osm_base\":\"2026-11-30T08:00:00Z\"},"
            + "\"elements\":[{\"type\":\"count\",\"tags\":{\"total\":137,\"nodes\":110,\"ways\":25,\"relations\":2}}]"
            + "}";

    @Test
    void extractsOsmBaseTimestamp() {
        assertEquals("2026-11-29T15:03:56Z",
                CountJsonParser.extractString(REAL_SHAPE_REPLY, "timestamp_osm_base"));
        assertEquals("2026-11-30T08:00:00Z",
                CountJsonParser.extractString(BARE_NUMBER_REPLY, "timestamp_osm_base"));
    }

    @Test
    void extractStringMissingKeyReturnsEmpty() {
        assertEquals("", CountJsonParser.extractString(REAL_SHAPE_REPLY, "not_a_key"));
    }

    @Test
    void extractsCountsFromQuotedNumbers() {
        assertEquals(2403, CountJsonParser.extractTotal(REAL_SHAPE_REPLY));
        assertEquals(2216, CountJsonParser.extractTypeCount(REAL_SHAPE_REPLY, "node"));
        assertEquals(181, CountJsonParser.extractTypeCount(REAL_SHAPE_REPLY, "way"));
        assertEquals(6, CountJsonParser.extractTypeCount(REAL_SHAPE_REPLY, "relation"));
    }

    @Test
    void extractsCountsFromBareNumbers() {
        assertEquals(137, CountJsonParser.extractTotal(BARE_NUMBER_REPLY));
        assertEquals(110, CountJsonParser.extractTypeCount(BARE_NUMBER_REPLY, "node"));
        assertEquals(25, CountJsonParser.extractTypeCount(BARE_NUMBER_REPLY, "way"));
        assertEquals(2, CountJsonParser.extractTypeCount(BARE_NUMBER_REPLY, "relation"));
    }

    @Test
    void unknownTypeReturnsZero() {
        assertEquals(0, CountJsonParser.extractTypeCount(REAL_SHAPE_REPLY, "changeset"));
    }

    @Test
    void metaLinesShape() {
        String[] lines = DatasetImporter.countMetaLines(REAL_SHAPE_REPLY);
        assertEquals("timestamp_osm_base=2026-11-29T15:03:56Z", lines[0]);
        assertEquals("total=2403", lines[1]);
        assertEquals("node=2216", lines[2]);
        assertEquals("way=181", lines[3]);
        assertEquals("relation=6", lines[4]);
    }

    @Test
    void emptyReplyIsSafe() {
        assertEquals("", CountJsonParser.extractString("", "timestamp_osm_base"));
        assertEquals(0, CountJsonParser.extractTotal(""));
        assertEquals(0, CountJsonParser.extractTypeCount("", "node"));
    }
}
