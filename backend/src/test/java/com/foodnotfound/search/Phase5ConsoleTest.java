package com.foodnotfound;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Scanner;

import com.foodnotfound.console.RestaurantConsole;
import com.foodnotfound.service.RestaurantManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The extended Scanner menu re-prompts invalid choices and returns safely. */
class Phase5ConsoleTest {
    @TempDir Path data;

    @Test
    void advancedSearchRepromptsWithoutClosingSharedScanner() throws Exception {
        Fixture.referencePoints(data);
        Fixture.restaurantsFile(data, Fixture.ROW_TEMPLATE);
        RestaurantManager manager = new RestaurantManager();
        manager.setDataDir(data.toString());
        manager.load();
        String input = "4\nA\n\n\nwrong\nA\n\nALL\nDISTANCE\n0\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (PrintStream output = new PrintStream(bytes, true, StandardCharsets.UTF_8);
             Scanner scanner = new Scanner(input)) {
            System.setOut(output);
            new RestaurantConsole(manager).run(scanner);
            assertTrue(scanner.ioException() == null);
        } finally {
            System.setOut(previous);
        }
        String transcript = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(transcript.contains("Choose one of the listed options."));
        assertTrue(transcript.contains("Found 1 outlet"));
        assertTrue(transcript.contains("Back to the main menu."));
    }
}
