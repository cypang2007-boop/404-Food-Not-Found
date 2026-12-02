package com.foodnotfound;

import com.foodnotfound.controller.RestaurantController;
import com.foodnotfound.io.RestaurantFileManager;
import com.foodnotfound.model.ReferenceLists;
import com.foodnotfound.pipeline.ZoneAssigner;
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
}
