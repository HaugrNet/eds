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
package net.haugr.eds.api.responses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class EDSResponseTest {

    private static final String CUT = "... (cut)";

    @Test
    void testClassFlow() {
        final EDSResponse response = new EDSResponse();
        response.setReturnCode(ReturnCode.ERROR);
        response.setReturnMessage(ReturnCode.ERROR.getDescription());

        assertEquals(ReturnCode.ERROR.getCode(), response.getReturnCode());
        assertEquals(ReturnCode.ERROR.getDescription(), response.getReturnMessage());
        assertFalse(response.isOk());
    }

    @Test
    void testError() {
        final String msg = "FetchCircle Request failed due to Verification Problems.";
        final EDSResponse response = new EDSResponse(ReturnCode.VERIFICATION_WARNING, msg);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals(msg, response.getReturnMessage());
        assertFalse(response.isOk());
    }

    @Test
    void testAMessageWithMoreCharactersThanTheLimitIsCutAndSaysSo() {
        // The contract names this limit.
        assertEquals(2000, Constants.MAX_RETURN_MESSAGE_LENGTH);
        final String longest = "x".repeat(Constants.MAX_RETURN_MESSAGE_LENGTH);
        final String cut = "x".repeat(Constants.MAX_RETURN_MESSAGE_LENGTH - CUT.length()) + CUT;
        final EDSResponse set = new EDSResponse();
        set.setReturnMessage(longest + 'x');

        assertEquals(longest, new EDSResponse(longest).getReturnMessage());
        assertEquals(cut, new EDSResponse(longest + 'x').getReturnMessage());
        assertEquals(cut, new EDSResponse(ReturnCode.VERIFICATION_WARNING, longest.repeat(1000)).getReturnMessage());
        assertEquals(cut, set.getReturnMessage());
        // The other answers are built on this one.
        assertEquals(cut, new EntryResponse(ReturnCode.VERIFICATION_WARNING, longest + 'x').getReturnMessage());
    }

    @Test
    void testAMessageIsNeverCutWithinACharacter() {
        final String faces = "\uD83D\uDE00".repeat(Constants.MAX_RETURN_MESSAGE_LENGTH);

        for (final String start : List.of("", "x")) {
            final String message = new EDSResponse(start + faces).getReturnMessage();
            assertTrue(message.length() > Constants.MAX_RETURN_MESSAGE_LENGTH - 2, message);
            assertTrue(message.length() <= Constants.MAX_RETURN_MESSAGE_LENGTH, message);
            final String text = message.substring(0, message.length() - CUT.length());
            assertEquals((start + faces).substring(0, text.length()), text);
            assertFalse(Character.isHighSurrogate(text.charAt(text.length() - 1)), message);
        }
    }

    @Test
    void testNoMessageStaysNone() {
        assertNull(new EDSResponse((String) null).getReturnMessage());
    }
}
