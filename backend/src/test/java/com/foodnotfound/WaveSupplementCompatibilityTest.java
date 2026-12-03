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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "wave.supplements", matches = "true")
class WaveSupplementCompatibilityTest {
    @Value("${app.data-dir:../data}")
    private String dataDir;
    @Value("${app.media-dir:../media}")
    private String mediaDir;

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
                .andExpect(jsonPath("$.enrichmentPriceItems").value(dataRows("price_items.txt")))
                .andExpect(jsonPath("$.enrichmentPriceProfiles").value(dataRows("price_profile.txt")))
                .andExpect(jsonPath("$.enrichmentMenuAssets").value(dataRows("menu_assets.txt")))
                .andExpect(jsonPath("$.enrichmentStorefrontPhotos").value(dataRows("storefront_photos.txt")))
                .andExpect(jsonPath("$.enrichmentOrphans").value(0));
        if (sample != null) {
            mvc.perform(get("/api/catalog/restaurants/{id}", TxtCodec.unescape(sample[1])))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contacts[0].type").value(TxtCodec.unescape(sample[2])))
                    .andExpect(jsonPath("$.contacts[0].value").value(TxtCodec.unescape(sample[4])))
                    .andExpect(jsonPath("$.contacts[0].scope").value(TxtCodec.unescape(sample[5])));
        }
        System.out.println("WAVE_CONTACT_LOAD " + count);
    }

    @Test
    void hostedMediaReturnsValidatedBytes() throws Exception {
        for (String row : Files.readAllLines(Path.of(dataDir,"menu_assets.txt")).stream().skip(2).toList()) {
            if (row.isBlank() || row.startsWith("#")) continue;
            String[] parts = row.split("\\|",-1);
            if ("HOSTED_MEDIA".equals(parts[10])) verifyMedia(TxtCodec.unescape(parts[6]));
        }
        for (String row : Files.readAllLines(Path.of(dataDir,"storefront_photos.txt")).stream().skip(2).toList()) {
            if (row.isBlank() || row.startsWith("#")) continue;
            verifyMedia(TxtCodec.unescape(row.split("\\|",-1)[2]));
        }
    }

    private int dataRows(String file) throws Exception {
        return (int) Files.readAllLines(Path.of(dataDir,file)).stream().skip(2)
                .filter(row -> !row.isBlank() && !row.startsWith("#")).count();
    }

    private void verifyMedia(String relative) throws Exception {
        Path root = Path.of(mediaDir).toAbsolutePath().normalize();
        Path file = root.resolve(relative).normalize();
        assertTrue(Files.isRegularFile(file) && file.toRealPath().startsWith(root.toRealPath()));
        assertTrue(javax.imageio.ImageIO.read(file.toFile())!=null);
        var response = mvc.perform(get("/media/"+relative)).andExpect(status().isOk()).andReturn().getResponse();
        String type = relative.toLowerCase(java.util.Locale.ROOT).endsWith(".png") ? "image/png" : "image/jpeg";
        assertTrue(type.equals(response.getContentType()));
        assertArrayEquals(Files.readAllBytes(file),response.getContentAsByteArray());
    }
}
