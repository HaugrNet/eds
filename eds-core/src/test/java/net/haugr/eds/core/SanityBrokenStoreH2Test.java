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
package net.haugr.eds.core;

import java.sql.SQLException;
import org.junit.jupiter.api.BeforeAll;

/**
 * <p>The sanity check and a store which can't be read, on H2: a view which
 * fails for one Data Object as PostgreSQL does for damaged data takes the
 * place of the table of the parts.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SanityBrokenStoreH2Test extends AbstractSanityBrokenStoreTest {

    @BeforeAll
    static void openDatabase() {
        use(LockDatabase.h2("sanity-broken-store"));
    }

    @Override
    protected String lockTimeout() {
        return "SET LOCK_TIMEOUT 1000";
    }

    @Override
    protected void breakTheLast() throws SQLException {
        execute(SanitySql.H2_BROKEN_PART);
        execute(SanitySql.H2_HIDE_PARTS);
        execute(SanitySql.H2_VIEW_WITH_BROKEN_PARTS);
    }

    @Override
    protected void mend() throws SQLException {
        execute(SanitySql.H2_DROP_VIEW);
        execute(SanitySql.H2_SHOW_PARTS);
    }

    @Override
    protected String state() {
        return "XX001";
    }

    /**
     * Called by the view.
     *
     * @return Never
     * @throws SQLException always, with the state of PostgreSQL for damaged data
     */
    public static byte[] brokenPart() throws SQLException {
        throw new SQLException("invalid page in block 7", "XX001");
    }
}
