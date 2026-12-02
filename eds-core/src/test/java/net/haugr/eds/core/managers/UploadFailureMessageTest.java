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

import java.io.IOException;
import java.io.UncheckedIOException;
import javax.crypto.AEADBadTagException;
import net.haugr.eds.core.exceptions.CryptoException;
import org.junit.jupiter.api.Test;

/**
 * What a client is told of the cause of an upload which failed: never the text of the JCE.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UploadFailureMessageTest {

    /** Fails without the change, as the text of the root cause, the JCE's, was told. */
    @Test
    void testAFailureOfTheJceIsToldWithTheTextOfEds() {
        final AEADBadTagException jce = new AEADBadTagException("Tag mismatch");
        assertEquals(CryptoException.FAILED, UploadDataManager.rootMessage(new UncheckedIOException(new IOException(jce))));
        assertEquals(CryptoException.FAILED, UploadDataManager.rootMessage(new IllegalStateException(new CryptoException(jce))));
        assertEquals("The public keys could not be read.",
                UploadDataManager.rootMessage(new IllegalStateException(new CryptoException("The public keys could not be read.", jce))));
    }

    @Test
    void testAnyOtherCauseIsToldWithItsOwnText() {
        assertEquals("Early EOF", UploadDataManager.rootMessage(new UncheckedIOException(new IOException("Early EOF"))));
        assertEquals("closed", UploadDataManager.rootMessage(new IllegalStateException("closed")));
    }
}
