package com.foodnotfound;

import com.foodnotfound.controller.RestaurantController;
import com.foodnotfound.exception.DatasetException;
import com.foodnotfound.io.ClusterFileManager;
import com.foodnotfound.model.SearchCriteria;
import com.foodnotfound.model.RestaurantMatch;
import com.foodnotfound.service.EnrichmentService;
import com.foodnotfound.service.RestaurantManager;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ClusterDeliveryTest {
    @TempDir Path directory;
    private static final String FIRST = "#schema=cluster_assignments.v1|source=teamlead-geography\n"
            + "#sourceStatus=DRAFT_NOT_APPROVED_WALKING_UNVERIFIED|previewSha256=" + "a".repeat(64) + "\n";
    private static final String HEADER = "restaurantId|clusterId|status\n";

    @Test
    void missingFileIsSafeAndMalformedCoverageIsRejected() throws Exception {
        Path file = directory.resolve("cluster_assignments.txt");
        var loader = new ClusterFileManager();
        String[] ids = {"R1", "R2"};
        assertEquals("", loader.load(file, ids, 2).getClusterId("R1"));
        String known = "R1|C300R-001|WALKING_UNVERIFIED\n";
        for (String invalid : new String[]{FIRST + HEADER + known,
                FIRST + HEADER + known + known,
                FIRST + HEADER + known + "R3|C300R-001|WALKING_UNVERIFIED\n",
                FIRST + HEADER + known + "R2||WALKING_UNVERIFIED\n",
                FIRST + "wrong|header|status\n" + known}) {
            Files.writeString(file, invalid);
            assertThrows(DatasetException.class, () -> loader.load(file, ids, 2));
        }
    }

    @Test
    void finalizedMembershipAndApiPreserveIndependentZones() throws Exception {
        Path stage = Path.of("../collection_work/teamlead/2026-12-02/staging/geo/cluster_assignments.txt");
        Path live = Path.of("../data");
        Path cluster = Files.isRegularFile(live.resolve("cluster_assignments.txt"))
                ? live.resolve("cluster_assignments.txt") : stage;
        assumeTrue(Files.isRegularFile(cluster), "finalized local cluster candidate is available");
        Files.copy(cluster, directory.resolve("cluster_assignments.txt"));
        for (String file : new String[]{"restaurants.txt", "reference_points.txt", "destination_zones.txt"}) {
            Files.copy(live.resolve(file), directory.resolve(file));
        }
        var manager = new RestaurantManager();
        var enrichment = new EnrichmentService(manager);
        var controller = new RestaurantController(manager, enrichment);
        ReflectionTestUtils.setField(controller, "dataDir", directory.toString());
        ReflectionTestUtils.setField(enrichment, "dataDir", directory.toString());
        ReflectionTestUtils.setField(enrichment, "mediaDir", directory.toString());
        ReflectionTestUtils.invokeMethod(controller, "startup");
        assertTrue(manager.isDatasetAvailable());
        var lookup = manager.getClusters();
        assertEquals(2248, lookup.assignedCount());
        assertEquals(367, lookup.clusterCount());
        String[] seen = new String[2248];
        int total = 0;
        int count = 0;
        String[] pair = null;
        for (int i = 0; i < manager.getRestaurantCount(); i++) {
            var row = manager.getByIdAt(i);
            String clusterId = lookup.getClusterId(row.getRestaurantId());
            assertFalse(clusterId.isBlank());
            assertEquals("WALKING_UNVERIFIED", lookup.getClusterStatus(row.getRestaurantId()));
            boolean fresh = true;
            for (int j = 0; j < count; j++) if (clusterId.equals(seen[j])) fresh = false;
            if (!fresh) continue;
            seen[count++] = clusterId;
            String[] members = lookup.getMemberIds(clusterId);
            total += members.length;
            for (String id : members) {
                if (!row.getZoneId().equals(manager.getById(id).getZoneId())) pair = new String[]{row.getRestaurantId(), id};
            }
        }
        assertEquals(2248, total);
        assertNotNull(pair);
        var a = controller.getById(pair[0]);
        var b = controller.getById(pair[1]);
        assertEquals(a.getClusterId(), b.getClusterId());
        assertNotEquals(a.getRestaurant().getZoneId(), b.getRestaurant().getZoneId());
        assertEquals(lookup.datasetVersion(), a.getClusterDatasetVersion());
        var criteria = new SearchCriteria();
        criteria.setZoneId(a.getRestaurant().getZoneId());
        criteria.setPageSize(50);
        var result = controller.search(criteria);
        RestaurantMatch match = null;
        for (int page = 1; page <= result.getPageCount() && match == null; page++) {
            criteria.setPage(page);
            for (var item : controller.search(criteria).getResults()) {
                if (pair[0].equals(item.getRestaurantId())) match = item;
            }
        }
        assertNotNull(match);
        assertEquals(a.getClusterId(), match.getClusterId());
        assertEquals(a.getRestaurant().getLat(), match.getLat());
        assertEquals(a.getRestaurant().getLon(), match.getLon());
    }
}

