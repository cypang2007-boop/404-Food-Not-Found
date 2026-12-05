package com.foodnotfound;

import com.foodnotfound.controller.RestaurantController;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.model.ReferenceLists;
import com.foodnotfound.pipeline.ZoneAssigner;
import com.foodnotfound.search.BudgetFilter;
import com.foodnotfound.search.MatchStatus;
import com.foodnotfound.search.PriceBandFilter;
import com.foodnotfound.search.SearchContext;
import com.foodnotfound.service.EnrichmentService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the normal zone loader and controller against isolated data. */
class GeoStagingCompatibilityTest {
    @TempDir Path temporary;

    private static ReferenceLists endpoint(Path root) {
        var controller = new RestaurantController(null, null);
        ReflectionTestUtils.setField(controller, "dataDir", root.toString());
        var response = controller.destinationZones();
        assertEquals(200, response.getStatusCode().value());
        return assertInstanceOf(ReferenceLists.class, response.getBody());
    }

    @Test
    void endpointDoesNotTruncate112Zones() throws Exception {
        StringBuilder zones = new StringBuilder("#schema=zones.v1\nZONE|Z99|Unknown\nEND\n");
        for (int i = 1; i <= 113; i++) {
            if (i == 99) continue;
            zones.append(String.format(Locale.ROOT, "ZONE|Z%03d|Zone %03d|approximate=true|carpoolAreaName=%nEND%n", i, i));
        }
        Path table = temporary.resolve("destination_zones.txt");
        Files.writeString(table, zones);
        assertEquals(113, new ZoneAssigner(table.toString()).getZones().length);
        ReferenceLists result = endpoint(temporary);
        assertEquals(112, result.getIds().length);
        assertEquals("Z113", result.getIds()[111]);
        assertFalse(Arrays.asList(result.getIds()).contains("Z99"));
    }

    @Test
    @EnabledIfSystemProperty(named = "geo.data", matches = ".+")
    void actualCandidateLoadsFromIsolatedCopy() throws Exception {
        Path root = Path.of(System.getProperty("geo.data")).toAbsolutePath();
        var stats = new RestaurantFileManager.LoadStats();
        var restaurants = new RestaurantFileManager().load(root.toString(), stats);
        assertEquals(2248, restaurants.length);
        var offered = endpoint(root);
        assertEquals(112, offered.getIds().length);
        assertFalse(Arrays.asList(offered.getIds()).contains("Z99"));
        assertEquals(112, Arrays.stream(offered.getNames()).map(name -> name.toLowerCase(Locale.ROOT)).distinct().count());
        assertEquals(112, new ZoneAssigner(root.resolve("destination_zones.txt").toString()).getZones().length);
        for (var restaurant : restaurants) {
            assertTrue(Arrays.asList(offered.getIds()).contains(restaurant.getZoneId()), restaurant.getRestaurantId());
        }
        System.out.println("Geo compatibility: 2248 restaurants, 112 zone IDs, unique display names, no Z99.");
    }

    /**
     * Exercise the normal loader on the staged reference prices.
     * Precondition: price.candidate and integration.zones name the staged files.
     * Postcondition: reference prices remain unknown to bands and strict budgets.
     */
    @Test
    @EnabledIfSystemProperty(named = "price.candidate", matches = ".+")
    void actualPriceCandidateLoadsFromIsolatedCopy() throws Exception {
        Files.copy(Path.of(System.getProperty("price.candidate")), temporary.resolve("restaurants.txt"));
        Path zones = temporary.resolve("destination_zones.txt");
        String zoneSource = System.getProperty("integration.zones", "../collection_work/teamlead/2026-12-02/staging/geo/destination_zones.txt");
        Files.copy(Path.of(zoneSource), zones);
        assertEquals(112, new ZoneAssigner(zones.toString()).getZones().length);
        var offered = endpoint(temporary);
        assertEquals(112, offered.getIds().length);
        assertFalse(Arrays.asList(offered.getIds()).contains("Z99"));
        var context = new SearchContext(new EnrichmentService(null), null);
        var bands = new PriceBandFilter(new String[] {"P1", "P2", "P3", "P4", "P5"});
        var strictBudget = new BudgetFilter(2000, true);
        assertTrue(strictBudget.isHard(context));
        var stats = new RestaurantFileManager.LoadStats();
        var restaurants = new RestaurantFileManager().load(temporary.toString(), stats);
        assertEquals(2248, restaurants.length);
        assertEquals(2248, stats.rowsLoaded);
        assertEquals(0, stats.skippedRows);
        int priced = 0;
        for (var restaurant : restaurants) {
            assertTrue("Z99".equals(restaurant.getZoneId())
                    || Arrays.asList(offered.getIds()).contains(restaurant.getZoneId()));
            assertArrayEquals(new String[] {"PX"}, restaurant.getPriceBandIds());
            if (restaurant.isPriceKnown()) {
                assertTrue(restaurant.getPriceBasis().startsWith("REF_"), restaurant.getRestaurantId());
                assertEquals(MatchStatus.UNKNOWN, bands.evaluate(restaurant, context), restaurant.getRestaurantId());
                context.setLastBudget(null);
                assertEquals(MatchStatus.UNKNOWN, strictBudget.evaluate(restaurant, context), restaurant.getRestaurantId());
                assertNotNull(context.getLastBudget(), restaurant.getRestaurantId());
                assertEquals("UNKNOWN", context.getLastBudget().budgetMatch, restaurant.getRestaurantId());
                priced++;
            }
        }
        assertTrue(priced > 0);
        System.out.printf("Integration compatibility: loaded=%d skipped=%d zones=%d refPrices=%d "
                + "bandUnknown=%d strictBudgetUnknown=%d%n",
                stats.rowsLoaded, stats.skippedRows, offered.getIds().length, priced, priced, priced);
    }
}
