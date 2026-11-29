package com.foodnotfound.util;

/**
 * Name normalisation and similarity for the deduplication stage (plan Section
 * 11.2). Pure String work, no regex beyond simple checks, so a first-year
 * reader can follow every step.
 */
public final class TextNormalizer {

    /**
     * Filler words stripped before comparing outlet names (plan Section 11.2):
     * they carry no identity — "Restoran Ali" and "Ali Restaurant" are one shop.
     * Order matters: longer phrases first so "kedai makan" goes before "kedai".
     */
    private static final String[] FILLER_WORDS = {
            "kedai makan", "restoran", "restaurant", "sdn bhd", "enterprise",
            "cafe", "café", "kafe"
    };

    private TextNormalizer() {
        // static-only class: never instantiated
    }

    /**
     * Normalise an outlet name for comparison: lower-case, keep letters/digits
     * and spaces only, strip filler words, collapse runs of spaces, trim.
     * Precondition: name may be null or any text.
     * Postcondition: returns a comparable form; "Restoran Ali" and
     * "Ali Restaurant" both become "ali".
     */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        // 1. Lower-case.
        String s = name.toLowerCase();
        // 2. Replace every non-alphanumeric character with a space (punctuation,
        //    punctuation-accents, symbols all vanish).
        StringBuilder cleaned = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                cleaned.append(c);
            } else {
                cleaned.append(' ');
            }
        }
        s = cleaned.toString();
        // 3. Strip filler words (whole words only). Pad with spaces so words at
        //    the very start/end match too ("Restoran Ali" -> "ali").
        s = " " + s.trim() + " ";
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int w = 0; w < FILLER_WORDS.length; w++) {
                String word = FILLER_WORDS[w];
                String withSpaces = " " + word + " ";
                int idx = s.indexOf(withSpaces);
                if (idx >= 0) {
                    s = (s.substring(0, idx) + " " + s.substring(idx + withSpaces.length())).trim();
                    s = " " + s + " ";
                    changed = true;
                }
            }
        }
        s = s.trim();
        // 4. Collapse runs of spaces and trim.
        StringBuilder collapsed = new StringBuilder(s.length());
        boolean lastWasSpace = true; // trims leading spaces too
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ') {
                if (!lastWasSpace) {
                    collapsed.append(' ');
                }
                lastWasSpace = true;
            } else {
                collapsed.append(c);
                lastWasSpace = false;
            }
        }
        String result = collapsed.toString().trim();
        if (result.endsWith(" ")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /**
     * Name similarity in [0, 1]: 1 - levenshtein(a, b) / max(lengths).
     * Precondition: a and b are normalised forms (or any non-null strings).
     * Postcondition: 1.0 means equal, 0.0 means completely different.
     */
    public static double similarity(String a, String b) {
        if (a == null || b == null) {
            return 0.0;
        }
        if (a.isEmpty() && b.isEmpty()) {
            return 1.0;
        }
        int maxLen = Math.max(a.length(), b.length());
        if (maxLen == 0) {
            return 1.0;
        }
        return 1.0 - (double) levenshtein(a, b) / maxLen;
    }

    /**
     * Classic edit distance, hand-written with a rolling 2-D int array
     * (WIX1002 arrays topic; no library).
     * Precondition: a and b non-null.
     * Postcondition: returns the minimum number of single-character edits.
     */
    public static int levenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        // Two rows of the DP table (previous and current) - O(min) memory.
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j; // distance from a's empty prefix
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i; // distance to b's empty prefix
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                // Minimum of delete, insert, substitute.
                int delete = prev[j] + 1;
                int insert = curr[j - 1] + 1;
                int substitute = prev[j - 1] + cost;
                int min = delete < insert ? delete : insert;
                if (substitute < min) {
                    min = substitute;
                }
                curr[j] = min;
            }
            // Swap rows (copy current into previous for the next i).
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }
}
