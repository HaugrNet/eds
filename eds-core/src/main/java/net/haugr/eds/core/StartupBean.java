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

import java.util.List;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.ClaimCode;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.model.SchemaMigrations;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.VersionEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Startup Bean for EDS, which prepares and verifies the database, loads
 * the settings, and counts the Data Objects which are marked as failed. The
 * Sanity checks, also the one after the start, are scheduled by the runtime.</p>
 *
 * <p>If a {@link SchemaManager} is given, the startup first creates the EDS
 * schema, if it is missing, so an empty database (with only the database,
 * user and password prepared) is filled automatically. Without one, the
 * schema must already exist, as is the case for the tests.</p>
 *
 * <p>The bean does not start itself; the runtime invokes {@link #startup()},
 * and may repeat it while the outcome is {@link Outcome#UNREACHABLE}. The
 * runtime must also provide the {@link SchemaManager} for the database.</p>
 *
 * <p>The startup is deliberately not transactional, as the SchemaManager
 * commits the schema itself, and the verification only reads.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@ApplicationScoped
public class StartupBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(StartupBean.class);
    /** The schema version this EDS needs, see {@link SchemaMigrations}. */
    private static final int DB_VERSION = SchemaMigrations.CURRENT_VERSION;

    private final EntityManager entityManager;
    private final SanitizerBean sanitizerBean;
    private final SchemaManager schemaManager;
    private final Settings settings;

    public StartupBean() {
        this(null, null);
    }

    public StartupBean(final EntityManager entityManager, final SanitizerBean sanitizerBean) {
        this(entityManager, sanitizerBean, Settings.getInstance());
    }

    public StartupBean(final EntityManager entityManager, final SanitizerBean sanitizerBean, final Settings settings) {
        this(entityManager, sanitizerBean, null, settings);
    }

    /**
     * CDI Constructor.
     *
     * @param entityManager EDS EntityManager instance
     * @param sanitizerBean EDS Sanitizer Bean instance
     * @param schemaManager Creates the schema if missing, provided by the
     *                      runtime for the selected database
     */
    @Inject
    public StartupBean(final EntityManager entityManager, final SanitizerBean sanitizerBean, final SchemaManager schemaManager) {
        this(entityManager, sanitizerBean, schemaManager, Settings.getInstance());
    }

    /**
     * Full Constructor.
     *
     * @param entityManager EDS EntityManager instance
     * @param sanitizerBean EDS Sanitizer Bean instance
     * @param schemaManager Creates the schema if missing, or null if the
     *                      schema is created otherwise
     * @param settings      EDS Settings
     */
    public StartupBean(final EntityManager entityManager, final SanitizerBean sanitizerBean, final SchemaManager schemaManager, final Settings settings) {
        this.entityManager = entityManager;
        this.sanitizerBean = sanitizerBean;
        this.schemaManager = schemaManager;
        this.settings = settings;
    }

    /**
     * <p>Starts EDS: prepares the database (if a SchemaManager is given),
     * verifies it, loads the Settings, and counts the Data Objects which are
     * marked as failed. It reads no content.</p>
     *
     * <p>EDS is only reported ready, if the outcome is {@link Outcome#READY}.
     * The outcome {@link Outcome#UNREACHABLE} means that the database could
     * not be reached, and that the startup may be repeated. A database which
     * is reachable, but cannot be prepared, or has a different schema
     * version, is reported as {@link Outcome#FAILED}.</p>
     *
     * @return The outcome of the startup
     */
    public Outcome startup() {
        if (schemaManager != null) {
            final Outcome prepared = schemaManager.prepare();
            if (prepared != Outcome.READY) {
                settings.set(StandardSetting.IS_READY.getKey(), "false");
                return prepared;
            }
        }

        LOGGER.info("Check if Database is up-to-date.");
        if (!checkDatabase()) {
            return Outcome.FAILED;
        }

        LOGGER.info("Initialize the Settings.");
        initializeSettings();

        // Only counted, so the health is right at once: the content is checked after the start (see SanitizerSchedule in eds-quarkus).
        sanitizerBean.recount();

        return Outcome.READY;
    }

    /**
     * Sets the claim code of a stone without accounts, once the database is
     * ready (see {@link ClaimCode}): a random code is printed in the log, or
     * the operator's code is used. The start of a test stone, and nothing else,
     * opens the claim: until this is called, nothing claims the stone.
     *
     * @param testStone True for a test stone
     * @throws IllegalStateException if the operator's code is too short
     */
    public void armClaim(final boolean testStone) {
        final boolean hasAccounts = !testStone && (new CommonDao(entityManager).countMembers() != 0);
        ClaimCode.getInstance().start(testStone, hasAccounts, ClaimCode.configuredCode());
    }

    /**
     * Returns the message of the last failed connection attempt, if the
     * database could not be reached.
     *
     * @return Message of the last connection failure, or null
     */
    public String getLastConnectionError() {
        return (schemaManager != null) ? schemaManager.getLastConnectionError() : null;
    }

    private boolean checkDatabase() {
        boolean ready = false;

        try {
            final Query query = entityManager.createNamedQuery("version.findAll");
            final List<VersionEntity> result = CommonDao.findList(query);

            if (result.isEmpty()) {
                LOGGER.error("The table eds_versions has no row, so the version of the schema is not known. "
                        + "A restore which was cut leaves it so: restore the whole backup into an empty database, see \"Restore\" in RUNNING.md.");
            } else if (result.getFirst().getSchemaVersion() == DB_VERSION) {
                ready = true;
            } else {
                LOGGER.error("The database has the schema version {}, but this EDS needs the version {}. "
                        + "The schema is upgraded at startup from version {} on; an older database "
                        + "(a development build before EDS 2.0) must be created anew.", result.getFirst().getSchemaVersion(), DB_VERSION, SchemaMigrations.FIRST_VERSION);
            }
        } catch (EDSException e) {
            LOGGER.error("Problem with DB: {}", e.getMessage(), e);
        }

        settings.set(StandardSetting.IS_READY.getKey(), String.valueOf(ready));
        return ready;
    }

    private void initializeSettings() {
        final CommonDao dao = new CommonDao(entityManager);
        final List<SettingEntity> found = dao.findAllAscending(SettingEntity.class, "id");

        // A request may already have unlocked the stone and published checked settings during a startup retry.
        MasterKey.getInstance().whileLocked(() -> {
            for (final SettingEntity entity : found) {
                final String name = entity.getName();
                if (!SettingsSeal.isManifest(name) && !StandardSetting.IS_READY.getKey().equals(name)) {
                    settings.set(name, entity.getSetting());
                }
            }
        });
    }
}
