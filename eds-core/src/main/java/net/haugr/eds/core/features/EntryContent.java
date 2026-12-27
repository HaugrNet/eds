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

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.Entry;

/**
 * <p>What is told of an entry where a long content would be too much: in the
 * announcements of the socket, and in the answers of the resource API to the
 * writes of entries. The content is fetched instead.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class EntryContent {

    private EntryContent() {
        // Utility class, no instances.
    }

    /**
     * An entry without a content which is longer than
     * {@link Constants#MAX_ANNOUNCED_CONTENT}. The entry itself is never
     * changed, as others are told of the same one: such an entry is copied.
     *
     * @param entry The entry, or null
     * @return The same entry if its content may stay, else a copy without it
     */
    public static Entry withoutLong(final Entry entry) {
        final Entry result;
        if ((entry == null) || (entry.getContent() == null) || (entry.getContent().length() <= Constants.MAX_ANNOUNCED_CONTENT)) {
            result = entry;
        } else {
            result = new Entry();
            result.setEntryId(entry.getEntryId());
            result.setCircleId(entry.getCircleId());
            result.setFeature(entry.getFeature());
            result.setKind(entry.getKind());
            result.setPosition(entry.getPosition());
            result.setAbout(entry.getAbout());
            result.setName(entry.getName());
            result.setMemberId(entry.getMemberId());
            result.setAccountName(entry.getAccountName());
            result.setAdded(entry.getAdded());
            result.setChanged(entry.getChanged());
            result.setClosed(entry.getClosed());
        }

        return result;
    }
}
