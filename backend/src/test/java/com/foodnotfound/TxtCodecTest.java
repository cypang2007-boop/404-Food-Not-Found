package com.foodnotfound;

import org.junit.jupiter.api.Test;

import com.foodnotfound.util.TxtCodec;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Phase 3a TxtCodec tests: escaping for the pipe-separated TXT files. */
class TxtCodecTest {

    @Test
    void roundTripOfAllSpecialCharacters() {
        String original = "a|b;c\\d\ne";
        String escaped = TxtCodec.escape(original);
        // The escaped form contains no raw separators or newlines.
        assertEquals(false, escaped.contains("|"));
        assertEquals(false, escaped.contains(";"));
        assertEquals(false, escaped.contains("\n"));
        assertEquals(false, escaped.contains("\r"));
        // And it decodes back to exactly the original.
        assertEquals(original, TxtCodec.unescape(escaped));
    }

    @Test
    void roundTripEmptyAndNull() {
        assertEquals("", TxtCodec.escape(null));
        assertEquals("", TxtCodec.escape(""));
        assertEquals("", TxtCodec.unescape(null));
        assertEquals("", TxtCodec.unescape(""));
    }

    @Test
    void roundTripNormalTextUnchanged() {
        String text = "Restoran Contoh (KL)";
        assertEquals(text, TxtCodec.escape(text));
        assertEquals(text, TxtCodec.unescape(text));
    }

    @Test
    void roundTripEverySpecialCharAlone() {
        String[] cases = {"|", ";", "\\", "\n", "\r", "|||", "\\;|\n"};
        for (int i = 0; i < cases.length; i++) {
            assertEquals(cases[i], TxtCodec.unescape(TxtCodec.escape(cases[i])),
                    "round trip of [" + cases[i] + "]");
        }
    }

    @Test
    void unescapeKeepsUnknownEscapesLiterally() {
        // "\q" is not a known sequence: both characters survive so no data loss.
        assertEquals("\\q", TxtCodec.unescape("\\q"));
    }
}
