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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Only an answer with a file of assets/ is kept for a year.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AssetCacheTest {

    @Test
    void testOnlyAnAnswerWithTheFileIsKept() {
        assertEquals(AssetCache.KEPT, AssetCache.cacheControl(200));
        assertEquals(AssetCache.KEPT, AssetCache.cacheControl(206));
        assertEquals(AssetCache.KEPT, AssetCache.cacheControl(304));
        assertEquals(AssetCache.NOT_KEPT, AssetCache.cacheControl(404));
        assertEquals(AssetCache.NOT_KEPT, AssetCache.cacheControl(416));
        assertEquals(AssetCache.NOT_KEPT, AssetCache.cacheControl(500));
    }
}
