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

import jakarta.persistence.NoResultException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.Sanity;
import net.haugr.eds.api.requests.SanityRequest;
import net.haugr.eds.api.responses.SanityResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.DueObject;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.SanityDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Business Logic implementation for the EDS Sanity request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class SanityManager extends AbstractManager<SanityDao, SanityResponse, SanityRequest> {

    private static final Logger LOGGER = LoggerFactory.getLogger(SanityManager.class);
    private static final String STATUS = "status";
    private static final int ALL_PERCENT = 100;

    public SanityManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new SanityDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SanityResponse perform(final SanityRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.SANITY);
        Arrays.fill(request.getCredential(), (byte) 0);

        final List<DataEntity> found = findRecords(request);
        final List<Sanity> sanities = convertRecords(found);
        final SanityResponse response = new SanityResponse();
        response.setSanities(sanities);

        return response;
    }

    /**
     * The check is switched off with an interval of 0 days.
     *
     * @return True if the Data Objects are checked
     */
    public boolean isEnabled() {
        return settings.getSanityInterval() > 0;
    }

    /**
     * The most a run reads: {@code eds.sanity.check.max.percent} of the
     * storage capacity in force, counted as the capacity is, or no limit with
     * 100 percent. If a full stone would not be checked within the age of the
     * setting {@code eds.sanity.check.interval.days} with it, the log says so.
     *
     * @return The limit in bytes
     */
    public long findRunLimit() {
        final int percent = settings.getSanityMaxPercent();
        final int days = settings.getSanityInterval();
        final int runs = settings.getSanityFrequency().runsWithin(days);
        if ((days > 0) && (((long) percent * runs) < ALL_PERCENT)) {
            LOGGER.warn("A sanity run reads at most {} % of the storage capacity, and {} runs are made in {} days: a full stone is not checked within that time. "
                    + "Raise eds.sanity.check.max.percent to at least {}, or let the check run more often.", percent, runs, days, Math.ceilDiv(ALL_PERCENT, runs));
        }

        return (percent >= ALL_PERCENT) ? Long.MAX_VALUE : ((StorageCeiling.ceiling(settings, dao) / ALL_PERCENT) * percent);
    }

    /**
     * Removes the Sessions which have expired. The time is the one of the
     * stone (UTC), as the rows are written with, not the clock of the
     * database session.
     */
    public void clearExpiredSessions() {
        final Query query = dao.createNamedQuery("session.removeExpired").setParameter("now", Utilities.newDate());
        LOGGER.debug("expired {} sessions.", query.executeUpdate());
    }

    /**
     * Removes the accounts whose invitation has expired.
     */
    public void clearExpiredInvitations() {
        final Query query = dao.createNamedQuery("member.removeExpiredInvitations").setParameter("now", Utilities.newDate());
        LOGGER.debug("removed {} expired invitations.", query.executeUpdate());
    }

    /**
     * Counts the Data Objects marked as failed.
     *
     * @return Number of failed Data Objects
     */
    public long countFailed() {
        return (Long) dao.createNamedQuery("data.countWithStatus")
                .setParameter(STATUS, SanityStatus.FAILED)
                .getSingleResult();
    }

    /**
     * How many Data Objects are due for a check.
     *
     * @param dueDate The date from {@link #findDueDate()}
     * @return The number, 0 without a date
     */
    public long countDue(final LocalDateTime dueDate) {
        return (dueDate != null) ? (Long) dao.createNamedQuery("data.countDueForSanityCheck")
                .setParameter(STATUS, SanityStatus.OK)
                .setParameter("date", dueDate)
                .getSingleResult() : 0L;
    }

    /**
     * The longest ago that a Data Object which is not marked as failed was
     * checked.
     *
     * @return The date, or null if there is no such Data Object
     */
    public LocalDateTime findOldestCheck() {
        return (LocalDateTime) dao.createNamedQuery("data.findOldestSanityCheck")
                .setParameter(STATUS, SanityStatus.OK)
                .getSingleResult();
    }

    /**
     * A Data Object is due if it was last checked at this date or before it.
     * A run asks once, when it begins: with a later date, what it has just
     * checked could be due again.
     *
     * @return The date, or null if the checks are switched off
     */
    public LocalDateTime findDueDate() {
        final int days = settings.getSanityInterval();

        return (days > 0) ? Utilities.newDate().minusDays(days) : null;
    }

    /**
     * The next Data Objects which are due for a check, the one whose check is
     * the longest ago first, after the given one. A run goes on from the last
     * one it passed, so an object which could not be resolved (and keeps its
     * date) does not stop the ones behind it from being checked.
     *
     * @param dueDate    The date from {@link #findDueDate()}
     * @param maxResults Most Data Objects to return
     * @param after      Only the ones behind this one
     * @return The Data Objects
     */
    public List<DueObject> findNextBatch(final LocalDateTime dueDate, final int maxResults, final DueObject after) {
        final Query query = dao.createNamedQuery("data.findIdsForSanityCheck")
                .setParameter(STATUS, SanityStatus.OK)
                .setParameter("date", dueDate)
                .setParameter("lastChecked", after.checked())
                .setParameter("lastId", after.id())
                .setMaxResults(maxResults);

        return CommonDao.findList(query);
    }

    /**
     * The outcome of a check which came to its end.
     *
     * @param status The new Sanity status, BLOCKED if no verdict was stored, as the content is gone, or was held, changed or marked meanwhile
     * @param length The stored length of the content, 0 if it is gone
     * @param flaw   What is wrong with the content if it was marked as FAILED, else null; to log once the mark has committed
     */
    public record Outcome(SanityStatus status, long length, String flaw) {
    }

    /**
     * <p>Checks one Data Object: the digest over the stored ciphertext is
     * computed while reading it in batches (never the whole value), and
     * compared with the stored checksum. No key is needed. Not a security
     * control, the GCM tags are (DATA.md, "The checksum"); it finds silent
     * corruption.</p>
     *
     * <p>The digest is made with the algorithm the checksum was stored with
     * (the tag in front of it), so changing the hash algorithm setting
     * doesn't fail the content stored before the change. A stored value which
     * is not a checksum of this stone, such as one without a tag or with an
     * unknown one, fails the content, and is never checked with the current
     * algorithm. It is logged by the id only, never the stored text.</p>
     *
     * <p>A failure of the database is thrown: it says nothing about the
     * content, and the transaction is of no more use after it.</p>
     *
     * @param id Internal Id of the content
     * @return The outcome
     */
    public Outcome processEntity(final Long id) {
        Outcome outcome;

        try {
            final String stored = (String) dao.createNamedQuery("data.findChecksum").setParameter("id", id).getSingleResult();
            final long length = Math.max(0L, read(connection -> EncryptedDataStore.length(connection, id)));
            final String flaw = findFlaw(id, stored, length);
            final SanityStatus status = (flaw == null) ? SanityStatus.OK : SanityStatus.FAILED;
            // The check date is set, so the record is not checked again for a
            // while. A result for content which changed meanwhile is not
            // stored, and a result of OK is not stored over a mark of FAILED
            // which came meanwhile: only the content which was read first is
            // judged, and a mark is taken back by a replacement or a fetch only.
            // Nor is it waited for a row which another request holds.
            final boolean saved = new DataDao(dao.getEntityManager()).updateSanityStatusIfFreeAndNotFailed(id, status, stored);
            if (!saved) {
                // Nothing is stored and the check date is not set: the content is checked again by a later run, and a row
                // which was marked FAILED meanwhile keeps its mark (only OK rows are picked).
                LOGGER.info("The Data Object with the internal Id {} was held by a request, changed, deleted or marked FAILED while it was checked; its status is left as it is.", id);
            }
            outcome = saved ? new Outcome(status, length, flaw) : new Outcome(SanityStatus.BLOCKED, length, null);
        } catch (NoResultException e) {
            LOGGER.debug("The Data Object with the internal Id {} was deleted before it was checked.", id, e);
            outcome = new Outcome(SanityStatus.BLOCKED, 0, null);
        }

        return outcome;
    }

    /** What is wrong with the stored content, or null if it is sound. */
    private String findFlaw(final Long id, final String stored, final long length) {
        final HashAlgorithm algorithm = Checksum.isWellFormed(stored) ? Checksum.algorithmOf(stored) : null;
        final String flaw;
        if (algorithm == null) {
            flaw = "unknown hash algorithm or malformed checksum";
        } else {
            final int batchSize = settings.getStreamReadBatchSize();
            final String checksum = read(connection -> digest(connection, id, length, algorithm, batchSize));
            if (checksum == null) {
                flaw = "its stored data has a gap";
            } else {
                flaw = checksum.equals(stored) ? null : "its stored data is damaged";
            }
        }

        return flaw;
    }

    /**
     * Reads with the connection of the transaction. A failure is wrapped here,
     * as Hibernate logs two lines for each one it wraps, and a disk which
     * is broken can fail for every Data Object.
     */
    private <T> T read(final DataDao.ConnectionWork<T> work) {
        return new DataDao(dao.getEntityManager()).withConnection(connection -> {
            final T result;
            try {
                result = work.execute(connection);
            } catch (java.sql.SQLException e) {
                throw new PersistenceException("The stored data could not be read.", e);
            }
            return result;
        });
    }

    /**
     * The digest of the stored content of the given length, or null if the content has a gap. A failure to read from the database is thrown.
     */
    static String digest(final java.sql.Connection connection, final long id, final long length, final HashAlgorithm algorithm, final int batchSize) throws java.sql.SQLException {
        try {
            final java.security.MessageDigest digest = java.security.MessageDigest.getInstance(algorithm.getAlgorithm());
            try (java.io.InputStream stream = EncryptedDataStore.open(connection, id, 0, length, batchSize)) {
                final byte[] buffer = new byte[64 * 1024];
                int read = stream.read(buffer);
                while (read != -1) {
                    digest.update(buffer, 0, read);
                    read = stream.read(buffer);
                }
            }
            return Checksum.format(algorithm, digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new net.haugr.eds.core.exceptions.EDSException(net.haugr.eds.api.common.ReturnCode.INTEGRITY_ERROR, e.getMessage(), e);
        } catch (java.io.IOException e) {
            LOGGER.debug("The stored data of the Data Object with the internal Id {} could not be read to its end.", id, e);
            // The stream wraps a failure of the database; only a stream which ended early is a gap.
            if (e.getCause() instanceof java.sql.SQLException failure) {
                throw failure;
            }
            return null;
        }
    }

    private List<DataEntity> findRecords(final SanityRequest request) {
        final LocalDateTime since = (request.getSince() == null) ? Utilities.newDate(0L) : request.getSince();
        final List<DataEntity> found;

        if (request.getCircleId() != null) {
            // Find for specific Circle
            found = dao.findFailedRecords(request.getCircleId(), since);
        } else if (member.getMemberRole() == MemberRole.ADMIN) {
            // An administrator is allowed to retrieve all records for
            // all Circles.
            found = dao.findFailedRecords(since);
        } else {
            // Find for a specific Member, which will retrieve all records which
            // the member is Administrator for
            found = dao.findFailedRecords(member, since);
        }

        return found;
    }

    private static List<Sanity> convertRecords(final Collection<DataEntity> found) {
        final List<Sanity> sanities = new ArrayList<>(found.size());

        for (final DataEntity entity : found) {
            final Sanity sanity = new Sanity();
            sanity.setDataId(entity.getMetadata().getExternalId());
            sanity.setChanged(entity.getSanityChecked());
            sanities.add(sanity);
        }

        return sanities;
    }
}
