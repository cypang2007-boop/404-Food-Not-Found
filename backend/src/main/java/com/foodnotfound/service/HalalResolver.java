package com.foodnotfound.service;

import com.foodnotfound.model.HalalEvidence;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * Resolves one halal status per outlet from its dietary_evidence rows
 * (plan §13.4, decision D-7). Tier rules:
 * - T1 valid unexpired certificate (HALAL_DIRECTORY / CERTIFICATE_ON_SITE with
 *   certificateNo, validUntil empty-or->= today, checkedAt within 180 days)
 *   -> HALAL_CERTIFIED.
 * - T2 numberless directory listings and independent evidence (official website/social, signage, menu content)
 *   -> HALAL_INDICATED or NON_HALAL.
 * - T3 OSM tag -> INDICATED (yes|only) or NON_HALAL (no), always
 *   OSM_TAG_SUPPORTED, never verified.
 * - A higher tier overrides a lower one; the contradicted lower row is
 *   reported as CONFLICT_REVIEW. Contradiction inside one tier -> UNKNOWN +
 *   CONFLICT_REVIEW. An expired certificate is not T1 -> CERT_EXPIRED flag.
 * - Never derived from cuisine, name, category or vegetarian tags.
 */
public class HalalResolver {

    /** The resolved status for one outlet. */
    public static class Resolution {
        public String status = "UNKNOWN";
        public String tier = "";               // "T1" / "T2" / "T3" / ""
        public String sourceType = "";
        public String evidenceStatus = "UNKNOWN";
        public String certificateNo = "";
        public String validUntil = "";
        public String checkedAt = "";
        public String[] reviewFlags = new String[0];
        public String[] reviewNotes = new String[0];
        public String originalTag = "";        // preserved for T3 rows
    }

    private final String today;

    /**
     * Precondition: today is the ISO date the comparison is made against
     * (passed in so tests are deterministic).
     * Postcondition: resolve() uses that date for expiry/180-day checks.
     */
    public HalalResolver(String today) {
        this.today = today;
    }

    /**
     * Resolve one outlet's status from its evidence rows (highest tier wins).
     * Precondition: rows all belong to the same restaurantId.
     * Postcondition: exactly one status; conflicts are flagged, not guessed.
     */
    public Resolution resolve(HalalEvidence[] rows, int count) {
        Resolution out = new Resolution();
        if (count == 0) {
            return out; // UNKNOWN
        }
        String[] flags = new String[2];
        String[] notes = new String[count];
        String[] statuses = new String[count];
        int[] tiers = new int[count];
        int noteCount = 0;
        int flagCount = 0;

        // Find the best (highest) tier and the row that carries it.
        int bestTier = 0;
        int bestIdx = -1;
        boolean expiredFlag = false;
        for (int i = 0; i < count; i++) {
            int tier = rows[i].tier();
            if (tier == 3 && !isT1Valid(rows[i])) {
                if (!expiredFlag && hasExpired(rows[i])) {
                    flags[flagCount++] = "CERT_EXPIRED";
                    expiredFlag = true;
                }
                tier = 0;
            }
            statuses[i] = supportedStatus(rows[i], tier);
            tiers[i] = statuses[i].isEmpty() ? 0 : tier;
            tier = tiers[i];
            if (tier > bestTier) {
                bestTier = tier;
                bestIdx = i;
            }
        }
        // Contradiction inside the winning tier -> UNKNOWN + CONFLICT_REVIEW.
        if (bestIdx >= 0) {
            boolean winningTierConflict = false;
            for (int i = 0; i < count; i++) {
                if (tiers[i] == 0) continue;
                boolean contradicts = "NON_HALAL".equals(statuses[i]) != "NON_HALAL".equals(statuses[bestIdx]);
                if (contradicts) {
                    notes[noteCount++] = "CONFLICT_REVIEW " + rows[i].getRestaurantId()
                            + " " + rows[i].getEvidenceId() + " vs " + rows[bestIdx].getEvidenceId();
                    winningTierConflict |= tiers[i] == bestTier;
                }
            }
            if (noteCount > 0) {
                flags[flagCount++] = "CONFLICT_REVIEW";
                out.reviewNotes = trim(notes, noteCount);
            }
            if (winningTierConflict) {
                out.reviewFlags = trim(flags, flagCount);
                return out;
            }
            HalalEvidence best = rows[bestIdx];
            out.status = statuses[bestIdx];
            // Tier label: internal value 3 = T1 certificate, 2 = T2, 1 = T3 OSM.
            out.tier = bestTier == 3 ? "T1" : bestTier == 2 ? "T2" : "T3";
            out.sourceType = best.getSourceType();
            out.certificateNo = best.getCertificateNo();
            out.validUntil = best.getValidUntil();
            out.checkedAt = best.getCheckedAt();
            out.originalTag = best.getOriginalTag();
            out.evidenceStatus = bestTier == 1
                    ? "OSM_TAG_SUPPORTED" : "VERIFIED";
        }
        out.reviewFlags = trim(flags, flagCount);
        return out;
    }

    /** T1 validity: certificate number, unexpired, checked within 180 days. */
    private boolean isT1Valid(HalalEvidence row) {
        if (row.getCertificateNo() == null || row.getCertificateNo().isBlank()) return false;
        try {
            LocalDate now = LocalDate.parse(today);
            LocalDate checked = LocalDate.parse(row.getCheckedAt());
            return !checked.isAfter(now) && !checked.isBefore(now.minusDays(180))
                    && (row.getValidUntil().isEmpty()
                    || !LocalDate.parse(row.getValidUntil()).isBefore(now));
        } catch (DateTimeException | NullPointerException invalidDate) {
            return false;
        }
    }

    private boolean hasExpired(HalalEvidence row) {
        try {
            return LocalDate.parse(row.getValidUntil()).isBefore(LocalDate.parse(today));
        } catch (DateTimeException | NullPointerException invalidDate) {
            return false;
        }
    }

    private static String supportedStatus(HalalEvidence row, int tier) {
        if (tier == 3) return HalalEvidence.STATUS_CERTIFIED;
        if (tier == 2 && HalalEvidence.SRC_HALAL_DIRECTORY.equals(row.getSourceType())) {
            return HalalEvidence.STATUS_INDICATED;
        }
        if (tier == 2 && (HalalEvidence.STATUS_INDICATED.equals(row.getHalalStatus())
                || HalalEvidence.STATUS_NON_HALAL.equals(row.getHalalStatus()))) return row.getHalalStatus();
        if (tier == 1) {
            String tag = row.getOriginalTag();
            if (tag == null) return "";
            if (tag.startsWith("diet:halal=")) tag = tag.substring("diet:halal=".length());
            if ("yes".equals(tag) || "only".equals(tag)) return HalalEvidence.STATUS_INDICATED;
            if ("no".equals(tag)) return HalalEvidence.STATUS_NON_HALAL;
        }
        return "";
    }

    private static String[] trim(String[] arr, int count) {
        String[] out = new String[count];
        System.arraycopy(arr, 0, out, 0, count);
        return out;
    }
}
