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

import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.Sealed;
import net.haugr.eds.core.model.entities.TrusteeEntity;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Seals the rows which grant authority anew, for the operator who changed
 * one with SQL (a repair, or a restore into a database whose numbers
 * differ): the one-shot start mode of the stone, named by the system property
 * {@value #PROPERTY} or the environment variable {@value #VARIABLE}, never by
 * a setting or a request. It runs once the MasterKey is loaded, loads every
 * sealed row without the check, seals it, and says in the log which rows had a
 * seal which was wrong, so the operator sees what the repair changed and what
 * somebody else did. Whoever can start the stone with the mode can give it a
 * MasterKey source as well, so it gives no power which he hasn't got.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RowResealer {

    /** The system property which asks for the rows to be sealed anew at the start. */
    public static final String PROPERTY = "eds.reseal.on.start";
    /** The environment variable which asks for the rows to be sealed anew at the start. */
    public static final String VARIABLE = "EDS_RESEAL_ON_START";

    private static final Logger LOGGER = LoggerFactory.getLogger(RowResealer.class);
    private static final int BATCH = 500;
    private static final String LAST = "last";
    private static final String MEMBERS = "select e from MemberEntity e where e.id > :last order by e.id asc";
    static final String TRUSTEES = "select e from TrusteeEntity e left join fetch e.previousKey left join fetch e.key where e.id > :last order by e.id asc";
    private static final String CIRCLES = "select e from CircleEntity e where e.id > :last order by e.id asc";
    private static final String KEYS = "select e from KeyEntity e where e.id > :last order by e.id asc";
    private static final String FEATURES = "select e from FeatureEntity e where e.id > :last order by e.id asc";
    private static final String CIRCLE_FEATURES = "select e from CircleFeatureEntity e where e.id > :last order by e.id asc";
    private static final String METADATA = "select e from MetadataEntity e where e.id > :last order by e.id asc";
    private static final String ENTRIES = "select e from EntryEntity e where e.id > :last order by e.id asc";
    private static final String INVITATIONS = "select e from InvitationEntity e where e.id > :last order by e.id asc";

    private RowResealer() {
        // Utility class.
    }

    /**
     * What a run of the resealing did, for one table.
     *
     * @param table  The table
     * @param sealed The rows which were sealed anew
     * @param wrong  The rows whose seal was wrong before
     */
    public record Count(String table, int sealed, int wrong) {
    }

    /**
     * Whether the operator asked for the rows to be sealed anew at this start.
     *
     * @return True for {@code true} in the system property or the variable
     */
    public static boolean requested() {
        return Boolean.parseBoolean(System.getProperty(PROPERTY)) || Boolean.parseBoolean(System.getenv(VARIABLE));
    }

    /**
     * Seals every sealed row anew, in batches, in the transaction of the
     * caller. The MasterKey must be loaded.
     *
     * @param entityManager The entity manager
     * @return The counts of each table
     */
    public static List<Count> reseal(final EntityManager entityManager) {
        final List<Count> counts = new ArrayList<>();
        RowSealListener.withoutCheck(() -> {
            counts.add(table(entityManager, MemberEntity.TABLE, MEMBERS, MemberEntity.class));
            counts.add(table(entityManager, TrusteeEntity.TABLE, TRUSTEES, TrusteeEntity.class));
            counts.add(table(entityManager, InvitationEntity.TABLE, INVITATIONS, InvitationEntity.class));
            counts.add(table(entityManager, CircleEntity.TABLE, CIRCLES, CircleEntity.class));
            counts.add(table(entityManager, KeyEntity.TABLE, KEYS, KeyEntity.class));
            counts.add(table(entityManager, FeatureEntity.TABLE, FEATURES, FeatureEntity.class));
            counts.add(table(entityManager, CircleFeatureEntity.TABLE, CIRCLE_FEATURES, CircleFeatureEntity.class));
            counts.add(table(entityManager, MetadataEntity.TABLE, METADATA, MetadataEntity.class));
            counts.add(table(entityManager, EntryEntity.TABLE, ENTRIES, EntryEntity.class));
            counts.add(settings(entityManager));
        });
        for (final Count count : counts) {
            LOGGER.info("Sealed anew: table={} rows={} wrongBefore={}", count.table(), count.sealed(), count.wrong());
        }

        return counts;
    }

    /**
     * The settings are few: each is sealed, and the manifest of their names is written anew from the rows which are there.
     * The lock of the settings is taken first, as every writer of the manifest takes it, before any settings row is read
     * or written (a holder of the lock waits for those rows). The persistence context holds no settings row but the
     * manifest here: nothing in the start reads the others earlier, and the lock refreshes the manifest. A missing
     * manifest (the repair case) cannot be locked and is written anew.
     */
    private static Count settings(final EntityManager entityManager) {
        final CommonDao dao = new CommonDao(entityManager);
        if (dao.findSettingByName(SettingsSeal.MANIFEST) != null) {
            dao.lockSettings();
        }
        final List<SettingEntity> rows = dao.findAllAscending(SettingEntity.class, "id");
        int wrong = 0;
        for (final SettingEntity row : rows) {
            if (!row.isSealed() && !SettingsSeal.isManifest(row.getName())) {
                wrong++;
                LOGGER.warn("The seal was wrong, it is made anew: table={} key={}", SettingEntity.TABLE, row.getName());
            }
        }
        if (!SettingsSeal.namesHold(rows)) {
            wrong++;
            LOGGER.warn("The names of the settings were not as sealed (a row is missing or one was put in), they are sealed anew: table={} key={}",
                    SettingEntity.TABLE, SettingsSeal.MANIFEST);
        }
        rows.forEach(SettingEntity::reseal);
        entityManager.flush();
        SettingsSeal.renew(dao);
        entityManager.flush();
        final int sealed = rows.size();
        entityManager.clear();

        return new Count(SettingEntity.TABLE, sealed, wrong);
    }

    private static <E extends net.haugr.eds.core.model.entities.EDSEntity & Sealed> Count table(final EntityManager entityManager, final String table,
                                                                                               final String query, final Class<E> type) {
        int sealed = 0;
        int wrong = 0;
        long last = 0;
        List<E> batch = batch(entityManager, query, type, last);
        while (!batch.isEmpty()) {
            for (final E row : batch) {
                if (!row.isSealed()) {
                    wrong++;
                    if (LOGGER.isWarnEnabled()) {
                        LOGGER.warn("The seal was wrong, it is made anew: table={} key={}", table, row.sealKey());
                    }
                }
                warnIfOutOfBounds(table, row);
                row.reseal();
                sealed++;
                last = row.getId();
            }
            entityManager.flush();
            entityManager.clear();
            batch = batch(entityManager, query, type, last);
        }

        return new Count(table, sealed, wrong);
    }

    /** A value out of its bounds is not repaired by a seal: the row fails at every load until the value is corrected. */
    private static void warnIfOutOfBounds(final String table, final Sealed row) {
        if (!row.isSane() && LOGGER.isWarnEnabled()) {
            LOGGER.warn("A value is out of its bounds, sealing does not repair it, correct the column: table={} key={}", table, row.sealKey());
        }
    }

    private static <E> List<E> batch(final EntityManager entityManager, final String query, final Class<E> type, final long last) {
        return entityManager.createQuery(query, type).setParameter(LAST, last).setMaxResults(BATCH).getResultList();
    }
}
