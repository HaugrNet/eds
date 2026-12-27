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
package net.haugr.eds.api.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.SocketFrame;
import net.haugr.eds.api.dtos.TrusteeSecret;
import org.junit.jupiter.api.Test;

/**
 * Every id which enters the stone is put in lower case, whatever the case it
 * was sent in; an id in upper or mixed case passes the check.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class IdCaseTest {

    private static final String ID = "5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a";
    private static final String UPPER = "5D2A0C7E-8C4F-4D7B-9A2E-3F1B6C0D9E8A";
    private static final String MIXED = "5D2a0C7e-8C4f-4D7b-9A2e-3F1b6C0d9E8a";

    @Test
    void testLowerId() {
        assertNull(Constants.lowerId(null));
        assertEquals(ID, Constants.lowerId(UPPER));
        assertEquals(ID, Constants.lowerId(MIXED));
        assertEquals(ID, Constants.lowerId(ID));
        // No id: changed in case only, and still refused by the check.
        assertEquals("not-an-id", Constants.lowerId("NOT-AN-ID"));
        // A text longer than an id is not copied, however long it is.
        final String tooLong = UPPER + "A";
        assertSame(tooLong, Constants.lowerId(tooLong));
        assertFalse(Constants.ID_PATTERN.matcher(tooLong).matches());
        // The root locale, whatever the default one is (Turkish would give a dotless i).
        assertEquals("i\u0307", Constants.lowerId("\u0130"));
        assertFalse(Constants.ID_PATTERN.matcher(Constants.lowerId("NOT-AN-ID")).matches());
    }

    @Test
    void testTheConstructorOfTrusteeSecretLowersTheId() {
        assertEquals(ID, new TrusteeSecret(UPPER, "secret").getMemberId());
    }

    @Test
    void testIdsOfTheRequests() {
        final ProcessDataRequest data = new ProcessDataRequest();
        data.setDataId(UPPER);
        data.setCircleId(MIXED);
        data.setTargetCircleId(UPPER);
        data.setFolderId(MIXED);
        data.setTargetFolderId(UPPER);
        assertEquals(ID, data.getDataId());
        assertEquals(ID, data.getCircleId());
        assertEquals(ID, data.getTargetCircleId());
        assertEquals(ID, data.getFolderId());
        assertEquals(ID, data.getTargetFolderId());
        data.setFolderId(null);
        assertNull(data.getFolderId());

        final ProcessCircleRequest circle = new ProcessCircleRequest();
        circle.setCircleId(UPPER);
        circle.setMemberId(MIXED);
        assertEquals(ID, circle.getCircleId());
        assertEquals(ID, circle.getMemberId());

        final ProcessMemberRequest member = new ProcessMemberRequest();
        member.setMemberId(UPPER);
        member.setCircleId(MIXED);
        assertEquals(ID, member.getMemberId());
        assertEquals(ID, member.getCircleId());

        final ProcessTrusteeRequest trustee = new ProcessTrusteeRequest();
        trustee.setCircleId(UPPER);
        trustee.setMemberId(MIXED);
        assertEquals(ID, trustee.getCircleId());
        assertEquals(ID, trustee.getMemberId());

        final FetchDataRequest fetchData = new FetchDataRequest();
        fetchData.setCircleId(UPPER);
        fetchData.setDataId(MIXED);
        assertEquals(ID, fetchData.getCircleId());
        assertEquals(ID, fetchData.getDataId());

        final FetchTrusteeRequest fetchTrustee = new FetchTrusteeRequest();
        fetchTrustee.setCircleId(UPPER);
        fetchTrustee.setMemberId(MIXED);
        assertEquals(ID, fetchTrustee.getCircleId());
        assertEquals(ID, fetchTrustee.getMemberId());

        final FetchMemberRequest fetchMember = new FetchMemberRequest();
        fetchMember.setMemberId(UPPER);
        assertEquals(ID, fetchMember.getMemberId());

        final SanityRequest sanity = new SanityRequest();
        sanity.setCircleId(MIXED);
        assertEquals(ID, sanity.getCircleId());

        final EntryRequest entry = new EntryRequest();
        entry.setAbout(UPPER);
        assertEquals(ID, entry.getAbout());
    }

    @Test
    void testIdsOfTheDtos() {
        final Entry entry = new Entry();
        entry.setEntryId(UPPER);
        entry.setCircleId(MIXED);
        entry.setAbout(UPPER);
        entry.setMemberId(MIXED);
        assertEquals(ID, entry.getEntryId());
        assertEquals(ID, entry.getCircleId());
        assertEquals(ID, entry.getAbout());
        assertEquals(ID, entry.getMemberId());

        final TrusteeSecret secret = new TrusteeSecret();
        secret.setMemberId(UPPER);
        assertEquals(ID, secret.getMemberId());

        final SocketFrame frame = new SocketFrame();
        frame.setMemberId(UPPER);
        frame.setCircleId(MIXED);
        frame.setEntryId(UPPER);
        frame.setAbout(MIXED);
        frame.setTo(UPPER);
        frame.setDataId(MIXED);
        assertEquals(ID, frame.getMemberId());
        assertEquals(ID, frame.getCircleId());
        assertEquals(ID, frame.getEntryId());
        assertEquals(ID, frame.getAbout());
        assertEquals(ID, frame.getTo());
        assertEquals(ID, frame.getDataId());
    }

    @Test
    void testAnIdInUpperCasePassesTheCheck() {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setAction(Action.DELETE);
        request.setDataId(UPPER);

        assertFalse(request.validate().containsKey(Constants.FIELD_DATA_ID));
        request.setDataId("NOT-AN-ID");
        assertTrue(request.validate().containsKey(Constants.FIELD_DATA_ID));
    }
}
