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
package net.haugr.eds.testing.load;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * <p>The verdict of the load test on the stored bytes of the stone (R0.5):
 * it must fail on a drift, and on a run which never compared after the
 * load.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DriftCheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode samples(final String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void testNoDriftInASampleAfterTheLoadIsGood() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":1,\"values\":{\"storedBytesDrift\":0}},{\"sequence\":2,\"values\":{\"storedBytesDrift\":0}}]"), 1);
        assertTrue(check.good(), check.detail());
    }

    @Test
    void testADriftInAnySampleFailsTheRun() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":1,\"values\":{\"storedBytesDrift\":2}},{\"sequence\":2,\"values\":{\"storedBytesDrift\":0}}]"), 1);
        assertFalse(check.good());
        assertTrue(check.detail().contains("2 Circles"), check.detail());
    }

    @Test
    void testARunWithoutASampleAfterTheLoadFails() throws Exception {
        final Administrator.StoredBytesCheck check = Administrator.judgeStoredBytes(samples(
                "[{\"sequence\":3,\"values\":{\"storedBytesDrift\":0}}]"), 3);
        assertFalse(check.good());
        assertTrue(check.detail().contains("after the load"), check.detail());
    }

    @Test
    void testAStoneWhichDoesNotTellTheDriftOrCannotBeReadFails() throws Exception {
        assertFalse(Administrator.judgeStoredBytes(samples("[{\"sequence\":2,\"values\":{\"storageUsed\":1}}]"), 1).good());
        assertFalse(Administrator.judgeStoredBytes(null, 1).good());
        assertFalse(Administrator.judgeStoredBytes(samples("[]"), 1).good());
    }
}
