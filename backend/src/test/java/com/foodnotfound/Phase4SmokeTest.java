package com.foodnotfound;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Scanner;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foodnotfound.console.RestaurantConsole;
import com.foodnotfound.model.SearchResult;
import com.foodnotfound.service.RestaurantManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 4 smoke checks: the real restaurants.txt loads (read-only; the row
 * count is printed, not hard-asserted, so later re-exports do not break the
 * test) and the console menu drives the manager through a shared Scanner.
 */
class Phase4SmokeTest {

    @TempDir
    Path dir;

    private RestaurantManager manager;

    @BeforeEach
    void setup() throws IOException {
        // The real data directory (tests run from backend/).
        Path real = Path.of("..", "data");
        if (!Files.exists(real)) {
            real = Path.of("data");
        }
        manager = new RestaurantManager();
        manager.setDataDir(real.toString());
        manager.load();
    }

    @Test
    void realDatasetLoads() {
        assertTrue(manager.isDatasetAvailable(), "the real dataset must load");
        System.out.println("[smoke] real rows loaded: " + manager.getRestaurantCount()
                + ", skipped: " + manager.getLoadStats().skippedRows
                + ", ungraded evidence rows (per column): "
                + manager.getLoadStats().ungradedEvidenceRows
                + " (cat " + manager.getLoadStats().ungradedCategoryRows
                + ", cui " + manager.getLoadStats().ungradedCuisineRows
                + ", dish " + manager.getLoadStats().ungradedDishRows
                + ", meal " + manager.getLoadStats().ungradedMealRows + ")"
                + ", misaligned: " + manager.getLoadStats().evidenceMisalignedRows
                + ", dishEvidence rows: " + manager.getLoadStats().rowsWithDishEvidence
                + ", mealEvidence rows: " + manager.getLoadStats().rowsWithMealEvidence);
        // Structure assertions (values may change in 3d/3e/R3):
        assertTrue(manager.getRestaurantCount() > 0);
        assertEquals(0, manager.getLoadStats().skippedRows);
        assertEquals(0, manager.getLoadStats().evidenceMisalignedRows,
                "misaligned = non-empty evidence with a mismatched length: expected 0");
        assertEquals(0, manager.getLoadStats().rowsWithDishEvidence,
                "dishTypeEvidence is empty today (the R3 gate)");
        assertEquals(0, manager.getLoadStats().rowsWithMealEvidence,
                "mealTypeEvidence is empty today (the R3 gate)");
        // A real search works end to end.
        com.foodnotfound.model.SearchCriteria criteria = new com.foodnotfound.model.SearchCriteria();
        criteria.setCuisines(new String[] {"Japanese"});
        criteria.setSortBy("DISTANCE");
        SearchResult result = manager.search(criteria);
        assertTrue(result.getExactCount() > 0, "Japanese cuisine has real matches");
        System.out.println("[smoke] Japanese search: " + result.getExactCount() + " matches");
    }

    @Test
    void labelDistributionPrinted() {
        // Real-data check (print only, no hard assert: R3 will change it).
        // The approved R2 dry run gave 0/1089/577/433/67/82.
        int[] counts = new int[6];
        for (int i = 0; i < manager.getRestaurantCount(); i++) {
            com.foodnotfound.model.Restaurant r = manager.getByIdAt(i);
            int n = r.getCardLabels().length;
            if (n > 5) {
                n = 5;
            }
            counts[n]++;
        }
        System.out.println("[smoke] label distribution 0/1/2/3/4/5: "
                + counts[0] + "/" + counts[1] + "/" + counts[2] + "/"
                + counts[3] + "/" + counts[4] + "/" + counts[5]
                + " (R2 dry run: 0/1089/577/433/67/82)");
    }

    @Test
    void consoleMenuSearchAndViewAndBack() {
        // Drive the console with scripted input: search Japanese (all
        // origins), then an ID lookup with a wrong id, then 0 = back.
        String scripted = "1\nJapanese\nA\n2\nR99999\n3\nnot-a-number\n0\n";
        Scanner in = new Scanner(scripted);
        RestaurantConsole console = new RestaurantConsole(manager);
        console.run(in);
        // Reaching here without an exception means the menu loop handled all
        // inputs (including the invalid ones) and exited on 0.
        assertTrue(true);
    }
}
