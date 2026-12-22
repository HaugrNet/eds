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
package net.haugr.eds.core.model;

import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.SettingEntity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * <p>The seal of the settings: every row of the table is sealed, and one row
 * more, the manifest, holds the seal of the sorted names of the others. A row
 * which someone deleted from the database would let its setting fall back to
 * the default (no limit of failed logins, say) without a row to fail, so the
 * names are sealed as a whole: a row which is missing, or one which is put
 * in, changes the list.</p>
 *
 * <p>The settings are read at the start, before the MasterKey is loaded, so
 * they are not checked when they are read, but together, by {@link #holds},
 * once the key is there, and the memory of the stone is then set from the
 * rows which were checked (the start, and an unlock by request). What fails
 * isn't used: at the start the stone isn't ready, and a stone which runs
 * keeps the settings it has.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class SettingsSeal {

    /** The name of the row which holds the seal of the names; it is no setting. */
    public static final String MANIFEST = "eds.seal.manifest";

    private static final String MANIFEST_TABLE = "eds_settings/names";

    private SettingsSeal() {
        // Utility class.
    }

    /**
     * The seal of a list of names, as the manifest holds it.
     *
     * @param names The names of the settings which are stored, the manifest not among them
     * @return The seal of the names, in order
     */
    public static String manifestOf(final Collection<String> names) {
        return RowSeal.sign(fieldsOf(names));
    }

    private static RowSeal.Fields fieldsOf(final Collection<String> names) {
        final RowSeal.Fields fields = RowSeal.of(MANIFEST_TABLE);
        names.stream().sorted().forEach(fields::text);

        return fields;
    }

    /**
     * Whether the row is the manifest, which isn't a setting.
     *
     * @param name The name of a row
     * @return True for the manifest
     */
    public static boolean isManifest(final String name) {
        return MANIFEST.equals(name);
    }

    /**
     * Checks the stored settings together: each row has its seal, and the
     * manifest is there with the seal of the names which are. A row which
     * fails is counted and logged by the alarm, with its name and no value.
     * The MasterKey must be loaded.
     *
     * @param rows All the rows of the table
     * @return True if the settings are as the stone sealed them
     */
    public static boolean holds(final List<SettingEntity> rows) {
        boolean holds = true;
        for (final SettingEntity row : rows) {
            if (!row.isSealed()) {
                RowSealAlarm.failed(SettingEntity.TABLE, row.getName());
                holds = false;
            }
        }
        if (!namesHold(rows)) {
            // A row is missing or one was put in; the manifest itself, if it is there, holds no value to name.
            RowSealAlarm.failed(SettingEntity.TABLE, MANIFEST);
            holds = false;
        }

        return holds;
    }

    /**
     * Whether the manifest is there and holds the seal of the names which are, without any alarm. The seal is checked
     * as the seal of a row is, with the version of the MasterKey which made it and in constant time, so a manifest of
     * an older version holds while the MasterKey is being replaced.
     *
     * @param rows All the rows of the table
     * @return True if no row is missing and none was put in
     */
    public static boolean namesHold(final List<SettingEntity> rows) {
        SettingEntity manifest = null;
        final List<String> names = new ArrayList<>();
        for (final SettingEntity row : rows) {
            if (isManifest(row.getName())) {
                manifest = row;
            } else {
                names.add(row.getName());
            }
        }

        return (manifest != null) && (manifest.getSetting() != null) && RowSeal.verify(fieldsOf(names), manifest.getSetting());
    }

    /**
     * Writes the manifest anew from the rows which are there, in the
     * transaction which adds or removes a setting; the row itself is sealed
     * as the others. The caller holds the lock of the settings
     * ({@code CommonDao.lockSettings}), taken before it read the rows, except
     * the first setup, which runs under the lock of the setup on a database
     * without accounts.
     *
     * @param dao The DAO of the transaction
     */
    public static void renew(final CommonDao dao) {
        final List<SettingEntity> rows = dao.findAllAscending(SettingEntity.class, "id");
        SettingEntity manifest = null;
        final List<String> names = new ArrayList<>();
        for (final SettingEntity row : rows) {
            if (isManifest(row.getName())) {
                manifest = row;
            } else {
                names.add(row.getName());
            }
        }
        if (manifest == null) {
            manifest = new SettingEntity();
            manifest.setName(MANIFEST);
        }
        manifest.setSetting(manifestOf(names));
        dao.save(manifest);
    }
}
