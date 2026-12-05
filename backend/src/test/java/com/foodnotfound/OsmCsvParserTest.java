package com.foodnotfound;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.pipeline.OsmCandidate;
import com.foodnotfound.pipeline.OsmCsvParser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 3a parser tests: quoting rules, header-by-name, malformed counting and
 * the REAL raw file (2403 records; 2216 nodes / 181 ways / 6 relations).
 */
class OsmCsvParserTest {

    private static final String HEADER =
            "@type\t@id\t@lat\t@lon\tname\tname:en\tname:ms\tname:zh\talt_name\tbrand"
            + "\tamenity\tshop\tcuisine\tdiet:halal\tdiet:vegetarian\taddr:housenumber"
            + "\taddr:street\taddr:suburb\taddr:city\taddr:postcode\topening_hours"
            + "\twebsite\tcontact:website\tcheck_date\n";

    private static Path write(@TempDir Path dir, String content) throws IOException {
        Path p = dir.resolve("raw_test.tsv");
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        return p;
    }

    @Test
    void quotedFieldWithTabAndNewline(@TempDir Path dir) throws IOException {
        // PIDEZZA-like record: the website value contains newlines; the row has
        // the full 24 columns (21 tabs before the quoted field, 2 after).
        String raw = HEADER
                + "node\t11335014669\t3.1136934\t101.6632823\tPIDEZZA\t\t\t\t\t\t"
                + "restaurant\t\titalian_pizza;turkish\t\t\t\t\t\t\t\tMo-Su 10:00-22:00"
                + "\t\"https://g.co/kgs/2xcNxu\n03-4820 9602\n\n https://g.co/kgs/2xcNxu\"\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals(1, parser.getCount(), "one logical record despite 4 physical lines");
        assertEquals(0, parser.getMalformedCount());
        OsmCandidate c = result[0];
        assertEquals("node:11335014669", c.osmKey());
        assertEquals("PIDEZZA", c.getName());
        assertTrue(c.getWebsite().contains("\n"), "newlines inside the quoted value survive");
        assertTrue(c.getWebsite().contains("g.co"), "website content intact");
    }

    @Test
    void doubledQuoteIsOneLiteralQuote(@TempDir Path dir) throws IOException {
        String raw = HEADER
                + "node\t100\t3.1\t101.6\t\"Fish \"\"N\"\" Chips\"\t\t\t\t\t\t"
                + "restaurant\t\tfish_and_chips\t\t\t\t\t\t\t\t\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals(1, parser.getCount());
        assertEquals("Fish \"N\" Chips", result[0].getName(), "\"\" decodes to one quote");
    }

    @Test
    void crlfLineEndingsWork(@TempDir Path dir) throws IOException {
        // Replace the trailing newline with \r\n and use \r\n after the record.
        String raw = HEADER.replace("\n", "\r\n")
                + "node\t200\t3.2\t101.7\tKafe ABC\t\t\t\t\t\tcafe\t\tcoffee\t\t"
                + "\t\t\t\t\t\t\t\t\t\r\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals(1, parser.getCount(), "CRLF is handled like LF");
        assertEquals("Kafe ABC", result[0].getName());
    }

    @Test
    void columnsFoundByNameNotPosition(@TempDir Path dir) throws IOException {
        // Reordered header: name first, then @type/@id/@lat/@lon, rest after.
        String reordered = "name\t@type\t@id\t@lat\t@lon\tamenity\tcuisine\twebsite\n"
                + "Warung Satu\tnode\t300\t3.3\t101.8\tfood_court\tmalaysian\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, reordered).toString());
        assertEquals(1, parser.getCount());
        OsmCandidate c = result[0];
        assertEquals("node:300", c.osmKey(), "id/type found despite the reorder");
        assertEquals("Warung Satu", c.getName());
        assertEquals(3.3, c.getLat(), 1e-9);
        assertEquals(101.8, c.getLon(), 1e-9);
        assertEquals("malaysian", c.getCuisineRaw());
    }

    @Test
    void malformedRowCountedNotCrash(@TempDir Path dir) throws IOException {
        // Row 2 has a non-numeric id; row 3 is fine.
        String raw = HEADER
                + "node\tNOT_A_NUMBER\t3.1\t101.6\tBad Row\t\t\t\t\t\trestaurant\t\t\t"
                + "\t\t\t\t\t\t\t\t\t\n"
                + "node\t400\t3.1\t101.6\tGood Row\t\t\t\t\t\trestaurant\t\t\t"
                + "\t\t\t\t\t\t\t\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals(1, parser.getCount(), "only the good record is kept");
        assertEquals(1, parser.getMalformedCount(), "the bad record is counted");
        assertEquals("node:400", result[0].osmKey());
    }

    @Test
    void nameFallsBackToNameEnThenNameMs(@TempDir Path dir) throws IOException {
        // name empty, name:en filled -> name:en used.
        String raw = HEADER
                + "node\t500\t3.1\t101.6\t\tEnglish Name\t\t\t\t\trestaurant\t\t\t"
                + "\t\t\t\t\t\t\t\t\t\n"
                + "node\t501\t3.1\t101.6\t\t\tNama Melayu\t\t\t\trestaurant\t\t\t"
                + "\t\t\t\t\t\t\t\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals("English Name", result[0].getName());
        assertEquals("Nama Melayu", result[1].getName());
    }

    @Test
    void addressJoinsPresentPartsOnly(@TempDir Path dir) throws IOException {
        // housenumber + street + postcode only.
        String raw = HEADER
                + "node\t600\t3.1\t101.6\tKafe\t\t\t\t\t\tcafe\t\t\t\t\t\t"
                + "\t\t48\tJalan Telawi 5\t\t\t24/7\t\t\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals("48, Jalan Telawi 5", result[0].getAddress(), "blanks skipped, joined with ', '");
    }

    @Test
    void websiteFallsBackToContactWebsite(@TempDir Path dir) throws IOException {
        String raw = HEADER
                + "node\t700\t3.1\t101.6\tKafe\t\t\t\t\t\tcafe\t\t\t\t\t\t"
                + "\t\t\t\t\t\thttps://contact.example\t\n";
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(write(dir, raw).toString());
        assertEquals("https://contact.example", result[0].getWebsite());
    }

    @Test
    void realRawFileParsesTo2403Records() {
        // The real Phase 2 file (tests run from backend/, file at ../data/raw/).
        Path raw = Path.of("..", "data", "raw", "overpass_20261130_0000.txt");
        if (!Files.exists(raw)) {
            raw = Path.of("data", "raw", "overpass_20261130_0000.txt");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(raw), "raw file present");
        OsmCsvParser parser = new OsmCsvParser();
        OsmCandidate[] result = parser.parse(raw.toString());
        assertEquals(2403, parser.getCount(), "physical lines != records; quotes handled");
        assertEquals(0, parser.getMalformedCount(), "no malformed records in the real file");
        int nodes = 0, ways = 0, relations = 0;
        int missingCoords = 0;
        for (int i = 0; i < result.length; i++) {
            OsmCandidate c = result[i];
            if ("node".equals(c.getOsmType())) nodes++;
            else if ("way".equals(c.getOsmType())) ways++;
            else if ("relation".equals(c.getOsmType())) relations++;
            if (!c.hasCoordinates()) missingCoords++;
        }
        assertEquals(2216, nodes);
        assertEquals(181, ways);
        assertEquals(6, relations);
        assertEquals(0, missingCoords, "every real record has coordinates (PIDEZZA included)");
        // The PIDEZZA record must be intact (its website spans 3 physical lines).
        boolean foundPidezza = false;
        for (int i = 0; i < result.length; i++) {
            if ("node:11335014669".equals(result[i].osmKey())) {
                foundPidezza = true;
                assertTrue(result[i].getWebsite().contains("g.co/kgs"), "PIDEZZA website intact");
            }
        }
        assertTrue(foundPidezza, "PIDEZZA record present");
    }
}
