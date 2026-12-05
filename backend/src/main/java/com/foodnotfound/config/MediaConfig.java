package com.foodnotfound.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only static serving of /media/** from the configured media folder
 * (plan §8 / §13.5). No write endpoint exists; paths are validated to stay
 * inside app.media-dir (no "..", no absolute paths).
 */
@Configuration
@RestController
public class MediaConfig {

    private final com.foodnotfound.service.EnrichmentService enrichment;

    /** Uses the validated manifests to check hosting permission on each request. */
    public MediaConfig(com.foodnotfound.service.EnrichmentService enrichment) {
        this.enrichment = enrichment;
    }

    @Value("${app.media-dir:../media}")
    private String mediaDir;

    /**
     * Serve one media file read-only.
     * Precondition: any request path; untrusted input is validated here.
     * Postcondition: 200 with the file bytes and a safe filename, or 404 when
     * the path escapes the media dir or the file does not exist.
     */
    @GetMapping("/media/{*path}")
    public ResponseEntity<FileSystemResource> serve(@PathVariable String path) {
        // Strip the leading slash the wildcard pattern captures.
        String relative = path.startsWith("/") ? path.substring(1) : path;
        if (relative.contains("..") || !enrichment.allowsHosting(relative)) {
            return ResponseEntity.notFound().build();
        }
        File root = new File(mediaDir).getAbsoluteFile();
        File file = new File(root, relative).getAbsoluteFile();
        // Canonical-prefix check: the resolved file must stay inside the root.
        try {
            if (!file.toPath().toRealPath().startsWith(root.toPath().toRealPath())) {
                return ResponseEntity.notFound().build();
            }
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
        if (!file.isFile() || !file.canRead()) {
            return ResponseEntity.notFound().build();
        }
        FileSystemResource resource = new FileSystemResource(file);
        String contentType;
        try {
            contentType = Files.probeContentType(file.toPath());
        } catch (IOException e) {
            contentType = null; // fall through to the octet-stream default
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                contentType == null ? "application/octet-stream" : contentType));
        // Read-only hint; no execution, no directory listing.
        headers.set("Content-Disposition", "inline");
        return ResponseEntity.ok().headers(headers).body(resource);
    }
}
