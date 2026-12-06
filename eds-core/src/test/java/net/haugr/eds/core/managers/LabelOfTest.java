/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A label (the name of a Data Object, an entry or a status key, a display
 * name) is stored with plain, single spaces, so two spellings which look the
 * same are one label.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LabelOfTest {

    @ParameterizedTest
    @ValueSource(strings = {"a b", "a b", "a　b", "a b", "a b", "a b", "a  b", "a     b", " a b　"})
    void testEverySpaceInsideBecomesOnePlainSpace(final String label) {
        assertEquals("a b", AbstractManager.labelOf(label));
    }

    @Test
    void testTheNameIsTrimmedAndInNormalFormC() {
        assertEquals("café au lait", AbstractManager.labelOf("  café  au lait \t"));
        assertEquals("", AbstractManager.labelOf(null));
        assertEquals("", AbstractManager.labelOf("   "));
    }

    @Test
    void testWhatIsNotASpaceSeparatorIsLeftForTheRuleToRefuse() {
        // A tab, a line break, and the line and paragraph separators are never turned into a space.
        assertEquals("a\tb", AbstractManager.labelOf("a\tb"));
        assertEquals("a\nb", AbstractManager.labelOf("a\nb"));
        assertEquals("a b", AbstractManager.labelOf("a b"));
        assertEquals("a b", AbstractManager.labelOf("a b"));
        // Letters and astral code points pass unchanged, and a plain label is the same label.
        assertEquals("名前 🐦", AbstractManager.labelOf("名前　🐦"));
        assertEquals("Plain label", AbstractManager.labelOf("Plain label"));
    }

    @Test
    void testAPrefixIsNotTrimmed() {
        assertEquals("Screenshot ", AbstractManager.prefixOf("Screenshot\u00A0"));
        assertEquals("Screenshot ", AbstractManager.prefixOf("Screenshot  \u202F"));
        assertEquals(" ", AbstractManager.prefixOf(" "));
        assertEquals(" a b", AbstractManager.prefixOf("\u3000a\u00A0b"));
        assertEquals("caf\u00E9", AbstractManager.prefixOf("cafe\u0301"));
        assertNull(AbstractManager.prefixOf(null));
    }
}
