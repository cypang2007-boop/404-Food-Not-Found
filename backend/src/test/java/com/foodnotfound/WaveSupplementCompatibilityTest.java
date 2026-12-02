package com.foodnotfound;

import com.foodnotfound.util.TxtCodec;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "wave.supplements", matches = "true")
class WaveSupplementCompatibilityTest {
    @Value("${app.data-dir:../data}")
    private String dataDir;

    @Autowired
    private MockMvc mvc;

    @Test
    void approvedShapeContactsLoadAndAppearInDetail() throws Exception {
        var rows = Files.readAllLines(Path.of(dataDir, "restaurant_contacts.txt"));
        int count = 0;
        String[] sample = null;
        for (int i = 2; i < rows.size(); i++) {
            String row = rows.get(i);
            if (row.isBlank() || row.startsWith("#")) continue;
            count++;
            if (sample == null) sample = row.split("\\|", -1);
        }
        mvc.perform(get("/api/dataset/info")).andExpect(status().isOk())
                .andExpect(jsonPath("$.rowCount").value(2248))
                .andExpect(jsonPath("$.skippedCount").value(0))
                .andExpect(jsonPath("$.enrichmentContacts").value(count))
                .andExpect(jsonPath("$.enrichmentOrphans").value(0));
        if (sample != null) {
            mvc.perform(get("/api/restaurants/{id}", TxtCodec.unescape(sample[1])))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contacts[0].type").value(TxtCodec.unescape(sample[2])))
                    .andExpect(jsonPath("$.contacts[0].value").value(TxtCodec.unescape(sample[4])))
                    .andExpect(jsonPath("$.contacts[0].scope").value(TxtCodec.unescape(sample[5])));
        }
        System.out.println("WAVE_CONTACT_LOAD " + count);
    }
}
