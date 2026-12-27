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
package net.haugr.eds.core.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.Entry;
import org.junit.jupiter.api.Test;

/**
 * The copy of an entry which leaves a long content out.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntryContentTest {

    @Test
    void testALongContentIsLeftOutOfACopyAndStaysInTheEntry() throws ReflectiveOperationException {
        final String content = "A".repeat(Constants.MAX_ANNOUNCED_CONTENT + 1);
        final Entry entry = entry(content);

        final Entry copy = EntryContent.withoutLong(entry);

        assertNull(copy.getContent());
        assertEquals(content, entry.getContent());
        // Everything else is copied; a field which the entry of this test lacks fails it, so that a new one is not forgotten.
        for (final Method method : Entry.class.getDeclaredMethods()) {
            if (method.getName().startsWith("get") && !"getContent".equals(method.getName())) {
                assertNotNull(method.invoke(entry), method.getName());
                assertEquals(method.invoke(entry), method.invoke(copy), method.getName());
            }
        }
    }

    @Test
    void testAnEntryWhoseContentMayStayIsTheSame() {
        final Entry longest = entry("A".repeat(Constants.MAX_ANNOUNCED_CONTENT));
        final Entry without = entry(null);

        assertSame(longest, EntryContent.withoutLong(longest));
        assertSame(without, EntryContent.withoutLong(without));
        assertNull(EntryContent.withoutLong(null));
    }

    private static Entry entry(final String content) {
        final Entry entry = new Entry();
        entry.setEntryId("5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a");
        entry.setCircleId("6d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a");
        entry.setFeature("board");
        entry.setKind("note");
        entry.setPosition(42L);
        entry.setAbout("7d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a");
        entry.setName("the name");
        entry.setMemberId("8d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a");
        entry.setAccountName("alice");
        entry.setAdded(LocalDateTime.of(2026, 11, 1, 21, 50));
        entry.setChanged(LocalDateTime.of(2026, 11, 2, 21, 50));
        entry.setClosed(Boolean.TRUE);
        entry.setContent(content);
        return entry;
    }
}
