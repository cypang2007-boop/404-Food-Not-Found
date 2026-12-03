package com.foodnotfound.util;

/**
 * Escaping for the pipe-separated TXT files (plan Section 20): the field
 * separator '|', the list separator ';' and the escape character '\' itself,
 * plus newlines inside a value, must never appear raw in a stored field.
 *
 * Encoding: '\' -> "\\n"? No — precise scheme (each on its own):
 *   \  -> \\
 *   |  -> \p
 *   ;  -> \s
 *   \n -> \n   (one newline character)
 *   \r -> \r
 * Decoding reverses it exactly. Round-trip safe for any text.
 */
public final class TxtCodec {

    private TxtCodec() {
        // static-only class: never instantiated
    }

    /**
     * Escape one field value so it contains no raw | ; \ or newline.
     * Precondition: value may be null (treated as empty) or any text.
     * Postcondition: the returned String decodes back to the exact input.
     */
    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '|') {
                sb.append("\\p");
            } else if (c == ';') {
                sb.append("\\s");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Reverse of escape().
     * Precondition: value was produced by escape() (unknown escape sequences
     * are kept literally so bad data never silently disappears).
     * Postcondition: returns the original text.
     */
    public static String unescape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                if (next == '\\') {
                    sb.append('\\');
                } else if (next == 'p') {
                    sb.append('|');
                } else if (next == 's') {
                    sb.append(';');
                } else if (next == 'n') {
                    sb.append('\n');
                } else if (next == 'r') {
                    sb.append('\r');
                } else {
                    // Unknown escape: keep both characters as-is.
                    sb.append(c).append(next);
                }
                i++; // consume the second character of the pair
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
