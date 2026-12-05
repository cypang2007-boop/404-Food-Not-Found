package com.foodnotfound.api;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import com.foodnotfound.exception.APIServiceException;

/**
 * Minimal Overpass API client (plan Section 9.3). Uses java.net.HttpURLConnection
 * only — no HTTP library, no new dependency (master rules 5 and 15).
 *
 * Run it manually (DatasetImporter --fetch-only); there is no automatic schedule.
 */
public class OpenStreetMapService {

    private static final String ENDPOINT = "https://overpass-api.de/api/interpreter";
    private static final String USER_AGENT = "404FoodNotFound-UM-student-project/1.0";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 200_000;

    /** Backoff waits in seconds for HTTP 429/504 (plan Section 9.3): 3 retries. */
    private static final int[] RETRY_WAIT_SECONDS = {30, 60, 120};

    /**
     * POST one Overpass query and return the raw reply body.
     * Precondition: query is a complete Overpass QL statement (non-empty).
     * Postcondition: returns the untouched reply text; on transient HTTP errors
     * (429/502/503/504) it waits 30 s, 60 s, 120 s and retries (3 times) before
     * giving up.
     * @throws APIServiceException on I/O errors, timeouts, transient HTTP errors
     * after all retries, other HTTP errors, an empty body, or an Overpass error
     * body ("runtime error" / "rate_limited").
     */
    public String postQuery(String query) {
        int attempt = 0;
        while (true) {
            attempt++;
            HttpURLConnection conn = null;
            try {
                URL url = new URL(ENDPOINT);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                conn.setDoOutput(true);

                // Body is the query, URL-encoded as the "data" form field.
                String body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name());
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }

                int status = conn.getResponseCode();
                // 429 rate limit, 504 gateway timeout, and 502/503 overload are
                // all transient server states -> retry with backoff (plan risk R7).
                if (status == 429 || status == 502 || status == 503 || status == 504) {
                    if (attempt <= RETRY_WAIT_SECONDS.length) {
                        int waitSec = RETRY_WAIT_SECONDS[attempt - 1];
                        System.out.println("[Overpass] HTTP " + status + " - waiting " + waitSec
                                + "s before retry " + attempt + "/" + RETRY_WAIT_SECONDS.length);
                        sleepSeconds(waitSec);
                        continue;
                    }
                    throw new APIServiceException("Overpass still returning HTTP " + status
                            + " after " + RETRY_WAIT_SECONDS.length + " retries");
                }
                if (status != 200) {
                    throw new APIServiceException("Overpass returned HTTP " + status);
                }

                // Read the reply with a BufferedReader (master rule 3 style).
                StringBuilder reply = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        reply.append(line).append('\n');
                    }
                }
                String text = reply.toString();
                validateBody(text);
                return text;

            } catch (IOException e) {
                // Timeouts and connection failures: retry too, same backoff, since
                // the public server is often slow (plan risk R7).
                if (attempt <= RETRY_WAIT_SECONDS.length) {
                    int waitSec = RETRY_WAIT_SECONDS[attempt - 1];
                    System.out.println("[Overpass] I/O error (" + e.getMessage() + ") - waiting "
                            + waitSec + "s before retry " + attempt + "/" + RETRY_WAIT_SECONDS.length);
                    sleepSeconds(waitSec);
                    continue;
                }
                throw new APIServiceException("Overpass unreachable after retries: " + e.getMessage(), e);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }

    /**
     * Reject empty replies and Overpass error bodies.
     * Precondition: text may be any reply body (possibly null-ish/empty).
     * Postcondition: returns normally only for a usable reply.
     * @throws APIServiceException for an empty body or one containing
     * "runtime error" / "rate_limited".
     */
    private void validateBody(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new APIServiceException("Overpass returned an empty body");
        }
        String lower = text.toLowerCase();
        if (lower.contains("runtime error") || lower.contains("rate_limited")) {
            // Include the first line so the developer sees the actual reason.
            String firstLine = text.split("\n", 2)[0];
            throw new APIServiceException("Overpass error reply: " + firstLine);
        }
    }

    /** Interruptible sleep helper ( InterruptedException is not an API failure ). */
    private static void sleepSeconds(int seconds) {
        try {
            Thread.sleep(seconds * 1000L);
        } catch (InterruptedException ie) {
            // Restore the interrupt flag so callers can see the shutdown request.
            Thread.currentThread().interrupt();
            throw new APIServiceException("Overpass retry wait interrupted", ie);
        }
    }
}
