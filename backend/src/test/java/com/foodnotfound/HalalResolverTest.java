package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.model.HalalEvidence;
import com.foodnotfound.service.HalalResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Halal resolver tier tests (plan §13.4, decision D-7). */
class HalalResolverTest {

    private static final String TODAY = "2026-12-01";

    private final HalalResolver resolver = new HalalResolver(TODAY);

    private static HalalEvidence row(String id, String status, String sourceType,
                                     String certNo, String validUntil, String checkedAt,
                                     String originalTag) {
        return new HalalEvidence(id, "R00001", status, sourceType, "ref", certNo,
                "JAKIM", validUntil, "OUTLET", checkedAt, "T", "",
                originalTag, "", "");
    }

    @Test
    void validCertificateIsCertified() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "CERT-123", "2027-01-01", "2026-11-01", "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("HALAL_CERTIFIED", r.status);
        assertEquals("T1", r.tier);
        assertEquals("VERIFIED", r.evidenceStatus);
        assertEquals("CERT-123", r.certificateNo);
    }

    @Test
    void directoryListingWithoutCertificateNumberIsIndicated() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "", "2027-04-15", TODAY, "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("HALAL_INDICATED", r.status);
        assertEquals("T2", r.tier);
        assertEquals("", r.certificateNo);
        assertEquals(0, r.reviewFlags.length);
    }

    @Test
    void directoryListingAndIndependentNonHalalEvidenceConflict() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "", "", TODAY, ""),
                row("E2", HalalEvidence.STATUS_NON_HALAL, HalalEvidence.SRC_MENU_CONTENT,
                        "", "", TODAY, "")};
        HalalResolver.Resolution r = resolver.resolve(rows, rows.length);
        assertEquals("UNKNOWN", r.status);
        assertTrue(contains(r.reviewFlags, "CONFLICT_REVIEW"));
        assertEquals(1, r.reviewFlags.length);
    }

    @Test
    void numberedDirectoryCertificateMustHaveRealPastExpiryToBeFlagged() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "CERT-9", "2026-11-30", TODAY, "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("UNKNOWN", r.status);
        assertTrue(contains(r.reviewFlags, "CERT_EXPIRED"));
        rows[0].setValidUntil("not a date");
        assertEquals(0, resolver.resolve(rows, 1).reviewFlags.length);
        rows[0].setValidUntil(TODAY);
        assertEquals("HALAL_CERTIFIED", resolver.resolve(rows, 1).status);
    }

    @Test
    void expiredCertificateNotT1() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_CERTIFICATE_ON_SITE,
                        "CERT-9", "2026-01-01", "2026-11-01", "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        // Expired certificate alone: not T1 -> UNKNOWN (no other evidence).
        assertEquals("UNKNOWN", r.status);
        assertTrue(contains(r.reviewFlags, "CERT_EXPIRED"));
    }

    @Test
    void expiredCertificateWithOsmYesIsIndicatedWithFlag() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_CERTIFICATE_ON_SITE,
                        "CERT-9", "2026-01-01", "2026-11-01", ""),
                row("E2", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_OSM_TAG,
                        "", "", "2026-12-01", "yes")};
        HalalResolver.Resolution r = resolver.resolve(rows, 2);
        assertEquals("HALAL_INDICATED", r.status, "T3 wins over the dead T1");
        assertTrue(contains(r.reviewFlags, "CERT_EXPIRED"));
        assertEquals("yes", r.originalTag, "original tag preserved");
    }

    @Test
    void osmYesIsIndicatedTagSupported() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_OSM_TAG,
                        "", "", "2026-12-01", "yes")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("HALAL_INDICATED", r.status);
        assertEquals("T3", r.tier);
        assertEquals("OSM_TAG_SUPPORTED", r.evidenceStatus, "never verified");
        assertEquals("yes", r.originalTag);
    }

    @Test
    void osmNoIsNonHalal() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_NON_HALAL, HalalEvidence.SRC_OSM_TAG,
                        "", "", "2026-12-01", "no")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("NON_HALAL", r.status);
        assertEquals("OSM_TAG_SUPPORTED", r.evidenceStatus);
    }

    @Test
    void nonHalalAndIndicatedSameTierIsUnknown() {
        // Two T2 rows disagree -> UNKNOWN + CONFLICT_REVIEW.
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_NON_HALAL, HalalEvidence.SRC_MENU_CONTENT,
                        "", "", "2026-11-30", ""),
                row("E2", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_OFFICIAL_WEBSITE,
                        "", "", "2026-11-30", "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 2);
        assertEquals("UNKNOWN", r.status);
        assertTrue(contains(r.reviewFlags, "CONFLICT_REVIEW"));
    }

    @Test
    void validCertPlusOsmNoIsCertifiedWithConflict() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "CERT-1", "2027-06-01", "2026-11-20", ""),
                row("E2", HalalEvidence.STATUS_NON_HALAL, HalalEvidence.SRC_OSM_TAG,
                        "", "", "2026-11-20", "no")};
        HalalResolver.Resolution r = resolver.resolve(rows, 2);
        assertEquals("HALAL_CERTIFIED", r.status, "the higher tier wins");
        assertTrue(contains(r.reviewFlags, "CONFLICT_REVIEW"),
                "the contradicted lower row is flagged");
    }

    @Test
    void noRowsIsUnknown() {
        HalalResolver.Resolution r = resolver.resolve(new HalalEvidence[0], 0);
        assertEquals("UNKNOWN", r.status);
        assertEquals(0, r.reviewFlags.length);
    }

    @Test
    void staleCertificateNotT1() {
        // checkedAt 400 days ago: outside the 180-day window.
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_CERTIFIED, HalalEvidence.SRC_HALAL_DIRECTORY,
                        "CERT-2", "2027-06-01", "2025-10-01", "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 1);
        assertEquals("UNKNOWN", r.status, "stale certificate is not T1");
        assertEquals(0, r.reviewFlags.length, "stale evidence does not imply an expired certificate");
    }

    @Test
    void twoSameTierAgreeingRowsResolve() {
        HalalEvidence[] rows = {
                row("E1", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_OFFICIAL_WEBSITE,
                        "", "", "2026-11-30", ""),
                row("E2", HalalEvidence.STATUS_INDICATED, HalalEvidence.SRC_OFFICIAL_SOCIAL,
                        "", "", "2026-11-30", "")};
        HalalResolver.Resolution r = resolver.resolve(rows, 2);
        assertEquals("HALAL_INDICATED", r.status);
        assertEquals(0, r.reviewFlags.length);
    }

    @Test
    void independentEvidenceCannotClaimCertification() {
        HalalEvidence[] rows = {row("E1", "HALAL_CERTIFIED", "MENU_CONTENT", "", "", TODAY, "")};
        assertEquals("UNKNOWN", resolver.resolve(rows, 1).status);
        rows[0].setHalalStatus("HALAL_INDICATED");
        assertEquals("T2", resolver.resolve(rows, 1).tier);
    }

    @Test
    void originalTagControlsOsmResultAndAgreementNeedsNoReview() {
        HalalEvidence[] rows = {row("E1", "NON_HALAL", "OSM_TAG", "", "", TODAY, "diet:halal=only"),
                row("E2", "HALAL_CERTIFIED", "HALAL_DIRECTORY", "cert", "", TODAY, "")};
        assertEquals("HALAL_INDICATED", resolver.resolve(rows, 1).status);
        assertEquals(0, resolver.resolve(rows, 2).reviewFlags.length);
        rows[1].setCheckedAt("2026-12-02");
        assertEquals("T3", resolver.resolve(rows, 2).tier);
    }

    private static boolean contains(String[] arr, String value) {
        for (int i = 0; i < arr.length; i++) {
            if (value.equals(arr[i])) {
                return true;
            }
        }
        return false;
    }
}
