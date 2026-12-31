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

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.DataTypeEntity;
import net.haugr.eds.core.model.entities.Externable;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.SessionEntity;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Common DAO functionality, used throughout EDS.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public class CommonDao {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommonDao.class);

    // The content rows of a Circle, locked in the order of their IDs.
    private static final String LOCK_CONTENT_OF_CIRCLE = "SELECT id FROM eds_data WHERE metadata_id IN "
            + "(SELECT id FROM eds_metadata WHERE circle_id = ?) ORDER BY id FOR UPDATE";
    /** The answer for a Circle which is not there, also one deleted while a request waited for its lock. */
    public static final String NO_SUCH_CIRCLE = "No Circle could be found with the given Id.";
    /** The key of the advisory lock of the first setup, fixed: "EDSSETUP", cut. */
    public static final long SETUP_LOCK = 0x4544535345545550L;

    protected static final String EXTERNAL_ID = "externalId";
    protected static final String PARENT_ID = "parentId";
    protected static final String MEMBER = "member";
    protected static final String STATUS = "status";
    protected static final String SINCE = "since";
    protected static final String NAME = "name";
    protected final EntityManager entityManager;
    /** The check of a lock, given by the manager which counts its requests, or null. */
    private Consumer<String> lockGuard = null;
    // Changes of the stored bytes and of the number of objects of Circles, not yet written; by the
    // internal ID of the Circle, in order, see changeStoredBytes.
    private final Map<Long, StorageChange> storedBytesChanges = new TreeMap<>();
    private boolean storedBytesHeld = false;
    // The changes written by this DAO, together: of the stored bytes and of the objects.
    private long storedBytesWritten = 0;
    private long objectsWritten = 0;

    /** What a request changes in the row of storage of a Circle: stored bytes, and objects. */
    private static final class StorageChange {
        private long bytes = 0;
        private long objects = 0;

        private void add(final long moreBytes, final long moreObjects) {
            bytes += moreBytes;
            objects += moreObjects;
        }
    }

    /**
     * Gives the DAO the check which a lock of a row asks first: that the
     * request was counted as a write (see {@code WriteLimit}). The manager
     * which counts its requests gives it; a DAO without it locks as before.
     * Only the helpers which take a lock ask: reads, the lock which the first
     * account takes, and the flag which holds the stored bytes, do not.
     *
     * @param guard Called with the name of the lock helper, before it locks
     */
    public final void guardLocks(final Consumer<String> guard) {
        this.lockGuard = guard;
    }

    /**
     * Asks the check given to {@link #guardLocks}, if there is one.
     *
     * @param lock The name of the helper which is about to lock
     */
    protected final void guarded(final String lock) {
        if (lockGuard != null) {
            lockGuard.accept(lock);
        }
    }

    /**
     * Limits for the rest of the transaction how long a statement waits for
     * a lock of a row, see {@link LockTimeout}. On PostgreSQL the limit ends
     * with the transaction; on H2 it is put back with {@link #restoreLockWait}.
     *
     * @param millis The wait, in milliseconds
     * @return What {@link #restoreLockWait} needs to put the old limit back
     */
    public long limitLockWait(final long millis) {
        final long[] before = new long[1];
        entityManager.unwrap(Session.class).doWork(connection -> before[0] = LockTimeout.apply(connection, millis));

        return before[0];
    }

    /**
     * Puts back the limit which {@link #limitLockWait} replaced, where the
     * database keeps it for the connection (H2); nothing on PostgreSQL.
     *
     * @param previous What {@link #limitLockWait} answered
     */
    public void restoreLockWait(final long previous) {
        entityManager.unwrap(Session.class).doWork(connection -> LockTimeout.restore(connection, previous));
    }

    /**
     * The Entity Manager of this DAO, for a DAO of another kind which is to
     * work in the same persistence context.
     *
     * @return The Entity Manager
     */
    public EntityManager entityManager() {
        return entityManager;
    }

    /**
     * <p>Default Constructor.</p>
     *
     * @param entityManager EntityManager instance with transactional control
     */
    public CommonDao(final EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Prepares a new Named Query instance to be used directly.
     *
     * @param query Name of the Named Query
     * @return Prepared Query
     */
    public Query createNamedQuery(final String query) {
        return entityManager.createNamedQuery(query);
    }

    /**
     * <p>Persist, create or updates, an Entity. If it is derived from
     * {@link Externable}, then a new external Id (UUID) is set if it currently
     * does not have one.</p>
     *
     * <p>Regardless of an Entity is being created or updated, the method will
     * always update the alteration data and ensure that the creation date is
     * defined as well.</p>
     *
     * @param entity EDS Entity to persist (create or update)
     * @return Created or Updated EDS Entity
     */
    public EDSEntity save(final EDSEntity entity) {
        entity.setAltered(Utilities.newDate());
        final EDSEntity saved;

        if (entity.getId() == null) {
            if ((entity instanceof Externable externable) && (externable.getExternalId() == null)) {
                externable.setExternalId(UUID.randomUUID().toString());
            }
            entity.setAdded(Utilities.newDate());

            entityManager.persist(entity);
            saved = entity;
            if (entity instanceof CircleEntity circle) {
                // Every Circle has its row of stored bytes from the start;
                // without it, a change of them would be lost without notice.
                // The Circle's ID is set by the insert of persist (IDENTITY).
                // The Circle counts its weight, of which the root folder, which
                // is saved next, counts one object.
                entityManager.createNativeQuery("INSERT INTO eds_circle_storage (circle_id, object_count) VALUES (?, ?)")
                        .setParameter(1, circle.getId())
                        .setParameter(2, SchemaManager.CIRCLE_OBJECTS - 1)
                        .executeUpdate();
            } else if (entity instanceof MetadataEntity metadata) {
                // Every object is one counted unit: file, folder, thumbnail, entry, root and the folder of a feature.
                changeObjects(metadata.getCircle().getId(), 1);
            } else if (entity instanceof DataEntity data) {
                // New content saved as a whole adds its parts to its Circle;
                // content is only ever given to a new entity (see setData).
                changeStoredBytes(data.getMetadata().getCircle().getId(), data.storedLength());
            }
        } else {
            saved = entityManager.merge(entity);
        }

        return saved;
    }

    /**
     * The state of a violation of a unique constraint (SQL standard; PostgreSQL and H2).
     */
    private static final String UNIQUE_VIOLATION = "23505";

    /**
     * The states of a violation of a foreign key: PostgreSQL has one for a
     * missing parent and for a child which is left; H2 has one for each.
     */
    private static final Set<String> REFERENCE_VIOLATIONS = Set.of("23503", "23506");

    /** How deep the causes of an exception are searched for the SQL state. */
    private static final int MAX_CAUSES = 10;
    /** The row of a Trustee which is locked; LockSiteGuardTest knows this name as it knows the table. */
    private static final String TRUSTEE_BY_ID = "select t from TrusteeEntity t where t.id = :id";
    /** How many Circles a statement names at once. */
    private static final int CIRCLES_AT_ONCE = 500;
    /** How many of the accounts of the highest cost are looked at for one which holds; more than the rows a writer is likely to change. */
    private static final int COST_CANDIDATES = 8;

    /** The parameter of the named queries which find by the case folded name. */
    private static final String NAME_LOWER = "nameLower";
    private static final String EXTERNAL_CIRCLE_ID = "externalCircleId";

    /**
     * Saves an entity like {@link #save(EDSEntity)}, and writes it to the
     * database at once, so a unique constraint or a foreign key which the
     * database holds against the write is answered here, where the caller
     * knows what it means: a name which another request took at the same
     * moment is the same answer as the check of the name before it. The
     * check before is the answer to almost every request; this is for the one
     * which lost the race. Any other failure of the database goes on as it
     * was. See {@link #saveCheckedByConstraint} for a caller which must tell
     * the foreign keys apart.
     *
     * @param entity    The entity to save
     * @param unique    The refusal for a unique constraint, or null to let it go on
     * @param reference The refusal for a foreign key (a parent which is gone, or a child which exists), or null to let it go on
     * @return The saved entity
     */
    public EDSEntity saveChecked(final EDSEntity entity, final Supplier<? extends RuntimeException> unique, final Supplier<? extends RuntimeException> reference) {
        try {
            final EDSEntity saved = save(entity);
            entityManager.flush();
            return saved;
        } catch (PersistenceException e) {
            throw refusal(e, unique, reference);
        }
    }

    /**
     * Saves an entity as {@link #saveChecked} does, for a caller whose row has
     * more than one foreign key and who must tell them apart. The refusal for
     * a foreign key is made from the text of the database's failure, in lower
     * case, which names the constraint; the caller looks for the name of a
     * constraint of its own table in it. It is a name of its own, and not
     * an overload of {@code saveChecked}, because callers pass a literal null
     * as the refusal for a foreign key, which an overload would make ambiguous.
     *
     * @param entity    The entity to save
     * @param unique    The refusal for a unique constraint, or null to let it go on
     * @param reference The refusal for a foreign key, given the lower case text of the failure, or null to let it go on
     * @return The saved entity
     */
    public EDSEntity saveCheckedByConstraint(final EDSEntity entity, final Supplier<? extends RuntimeException> unique, final Function<String, ? extends RuntimeException> reference) {
        try {
            final EDSEntity saved = save(entity);
            entityManager.flush();
            return saved;
        } catch (PersistenceException e) {
            throw refusalByConstraint(e, unique, reference);
        }
    }

    /**
     * Writes what the transaction changed so far, and answers a violation of a
     * unique constraint or a foreign key as {@link #saveChecked} does: for a
     * name which is changed, or a row which is deleted.
     *
     * @param unique    The refusal for a unique constraint, or null to let it go on
     * @param reference The refusal for a foreign key, or null to let it go on
     */
    public void flushChecked(final Supplier<? extends RuntimeException> unique, final Supplier<? extends RuntimeException> reference) {
        try {
            entityManager.flush();
        } catch (PersistenceException e) {
            throw refusal(e, unique, reference);
        }
    }

    /**
     * The refusal for a failure of a checked write, or the failure itself. A
     * failure without an SQL state (a stale row of a lost race, which the
     * busy answer is for) is let through as it is.
     */
    static RuntimeException refusal(final PersistenceException failure, final Supplier<? extends RuntimeException> unique, final Supplier<? extends RuntimeException> reference) {
        final Function<String, ? extends RuntimeException> byText;
        if (reference == null) {
            byText = null;
        } else {
            byText = text -> reference.get();
        }

        return refusalByConstraint(failure, unique, byText);
    }

    /**
     * The refusal for a failure of a checked write, where the refusal for a
     * foreign key is given the lower case text of the failure, or the failure
     * itself. The one place which reads the SQL state.
     */
    static RuntimeException refusalByConstraint(final PersistenceException failure, final Supplier<? extends RuntimeException> unique, final Function<String, ? extends RuntimeException> reference) {
        final SQLException sql = firstSqlException(failure);
        final RuntimeException refusal;
        if ((sql == null) || (sql.getSQLState() == null)) {
            refusal = failure;
        } else if ((unique != null) && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
            refusal = unique.get();
        } else if ((reference != null) && REFERENCE_VIOLATIONS.contains(sql.getSQLState())) {
            refusal = reference.apply(textOf(sql));
        } else {
            refusal = failure;
        }

        return refusal;
    }

    private static String textOf(final SQLException sql) {
        final String message = sql.getMessage();
        final String text;
        if (message == null) {
            text = "";
        } else {
            text = message.toLowerCase(Locale.ROOT);
        }

        return text;
    }

    private static SQLException firstSqlException(final Throwable failure) {
        Throwable cause = failure;
        SQLException found = null;
        for (int depth = 0; (found == null) && (cause != null) && (depth < MAX_CAUSES); depth++) {
            if (cause instanceof SQLException sql) {
                found = sql;
            }
            cause = cause.getCause();
        }

        return found;
    }

    /**
     * Locks the row of a Data Object (or a folder) until the end of the
     * transaction, as the row of its Circle is: for a request which writes what
     * belongs to it, and must not run beside another which does the same.
     *
     * @param metadata The row
     * @return Whether the row is there, and locked; false if it was deleted meanwhile
     */
    public boolean lockMetadata(final MetadataEntity metadata) {
        guarded("lockMetadata");
        return !entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE id = ? FOR UPDATE")
                .setParameter(1, metadata.getId())
                .getResultList()
                .isEmpty();
    }

    /**
     * <p>Runs a read of many rows without the flush Hibernate does before
     * each query. That flush checks every entity of the
     * persistence context for changes, the byte arrays of the content among
     * them, so a read which runs a query for each of the rows it shows grew
     * with the square of them. What was changed before is written first; the
     * read itself must change nothing. The flush mode is set back afterwards,
     * so the rest of the transaction works as before.</p>
     *
     * @param read The read
     * @param <T>  What it gives
     * @return What the read gives
     */
    public <T> T reading(final Supplier<T> read) {
        entityManager.flush();
        // Hibernate's own mode, as JPA's has no MANUAL or ALWAYS to restore.
        // The session is the EntityManager's, not one to close here.
        final FlushMode mode = entityManager.unwrap(Session.class).getHibernateFlushMode();
        entityManager.unwrap(Session.class).setHibernateFlushMode(FlushMode.COMMIT);
        try {
            return read.get();
        } finally {
            entityManager.unwrap(Session.class).setHibernateFlushMode(mode);
        }
    }

    /**
     * The names of the Members of the given external IDs, in one query. The
     * rows are read as entities, so their seals, which cover the names, are
     * checked: a name changed in the database is not shown.
     *
     * @param externalIds External IDs of Members
     * @return The name of each Member found, by its external ID
     */
    public Map<String, String> findMemberNames(final Collection<String> externalIds) {
        final Map<String, String> names = HashMap.newHashMap(externalIds.size());
        if (!externalIds.isEmpty()) {
            for (final MemberEntity member : entityManager.createQuery("select m from MemberEntity m where m.externalId in :ids", MemberEntity.class)
                    .setParameter("ids", externalIds)
                    .getResultList()) {
                names.put(member.getExternalId(), member.getName());
            }
        }
        return names;
    }

    /**
     * Takes entities out of the persistence context, so they aren't checked
     * for changes at the commit. Only for entities which were read and
     * have no change which isn't written yet.
     *
     * @param entities The entities
     */
    public void detach(final Collection<? extends EDSEntity> entities) {
        entities.forEach(entityManager::detach);
    }

    /**
     * Forgets every entity which was read, so each is read from the database
     * again. What was changed before is written first. An entity which the
     * caller still holds may be read, but a change of it isn't saved any more.
     */
    public void startAnew() {
        entityManager.flush();
        entityManager.clear();
    }

    /**
     * Forgets every entity which was read. After an entity failed its seal the
     * context holds it, and a second read would give it without a check.
     */
    public void clear() {
        entityManager.clear();
    }

    public <E extends EDSEntity> E find(final Class<E> edsEntity, final Long id) {
        return entityManager.find(edsEntity, id);
    }

    public <E extends Externable> E find(final Class<E> edsEntity, final String externalId) {
        final CriteriaBuilder builder = entityManager.getCriteriaBuilder();
        final CriteriaQuery<E> query = builder.createQuery(edsEntity);
        final Root<E> entity = query.from(edsEntity);
        query.select(entity).where(builder.equal(entity.get(EXTERNAL_ID), externalId));

        return findSingleRecord(entityManager.createQuery(query));
    }

    /**
     * <p>Uses the JPA {@link CriteriaBuilder} to create a new query to find
     * all matching records, sorted ascending according to the given
     * parameters.</p>
     *
     * <p>Text fields are sorted case-insensitively, so the order is the same
     * for all databases, regardless of their collation.</p>
     *
     * @param edsEntity The EDS Entity to find all records for
     * @param orderBy   The field to order the ascending sorting by
     * @param <E>       The EDS Entity to use in the query
     * @return List of sorted records from the database
     */
    public <E extends EDSEntity> List<E> findAllAscending(final Class<E> edsEntity, final String orderBy) {
        final CriteriaBuilder builder = entityManager.getCriteriaBuilder();
        final CriteriaQuery<E> query = builder.createQuery(edsEntity);
        final Root<E> entity = query.from(edsEntity);
        final Path<Object> field = entity.get(orderBy);
        if (String.class.equals(field.getJavaType())) {
            query.orderBy(builder.asc(builder.lower(field.as(String.class))));
        } else {
            query.orderBy(builder.asc(field));
        }

        return findList(entityManager.createQuery(query));
    }

    public <E extends EDSEntity> E getReference(final Class<E> edsEntity, final Long id) {
        return entityManager.getReference(edsEntity, id);
    }

    /**
     * Locks the row of a Circle until the end of the transaction, so writes
     * which must not run in parallel for one Circle are serialized, and reads
     * it anew under the lock. The lock alone doesn't reload an entity which is
     * in the persistence context already, and a request which waited for the
     * lock holds what it read before: a save of it would write the whole row
     * back, and undo what the holder of the lock committed (the external key
     * a rotation stored; RUNTIME.md, "Rules for each write"). So whatever is
     * changed on the Circle after this call is changed on the committed row.
     * The Circle is locked before it is changed; what was changed before this
     * call is written first (only the columns changed, see
     * {@link CircleEntity}), so it isn't lost.
     *
     * @param circle The Circle
     * @throws EDSException IDENTIFICATION_WARNING, {@link #NO_SUCH_CIRCLE}, if
     *                      the Circle was deleted while this waited for the lock
     */
    public void lockCircle(final CircleEntity circle) {
        guarded("lockCircle");
        entityManager.flush();
        try {
            entityManager.refresh(circle, LockModeType.PESSIMISTIC_WRITE);
        } catch (EntityNotFoundException e) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING, NO_SUCH_CIRCLE, e);
        }
    }

    /**
     * Locks the settings as a whole until the end of the transaction, exclusively: the manifest row, which every
     * stone that passes the seal check has and no request may name. Two changes of the settings, also of two stones
     * of one database, run one after the other, and the second reads what the first committed. The row is locked
     * explicitly, not by a write: a change of the value of a setting leaves the names, which the manifest seals,
     * as they were. What this transaction has to write is written first; the row is read anew under the lock.
     *
     * <p>The removal of a stored source, the manifest step of the MasterKey replacement and the start mode take it
     * too, and so does a stone which reads the settings again (alone, and with a limit on its wait). It comes
     * after the own Member row, which a change of the settings holds first (the manifest step holds
     * no Member row; the start mode takes it after the Member rows it wrote), and is a leaf: the transaction takes
     * no Circle, Trustee or stored-bytes row after it (RUNTIME.md, "The one order").</p>
     *
     * @throws RecordIntegrityException if the manifest is gone, which the seal check refuses before
     */
    public void lockSettings() {
        guarded("lockSettings");
        entityManager.flush();
        final SettingEntity manifest = findSettingByName(SettingsSeal.MANIFEST);
        if (manifest == null) {
            throw new RecordIntegrityException();
        }
        try {
            entityManager.refresh(manifest, LockModeType.PESSIMISTIC_WRITE);
        } catch (EntityNotFoundException e) {
            // Gone between the read and the lock.
            LOGGER.warn("The manifest of the settings was gone between the read and the lock.", e);
            throw new RecordIntegrityException();
        }
    }

    /**
     * Finds a Circle and locks its row until the end of the transaction. A
     * Circle which is gone gives null, also one which was deleted while this
     * waited for the lock, so work which runs beside the requests (e.g. the
     * rotation of its Circle Secret) can leave it alone. This holds for a
     * Circle which isn't in the persistence context yet; one which is gets
     * its lock there, which fails if its row is gone. The Circle is read
     * anew under the lock, as {@link #lockCircle} does, so it is never what
     * an earlier read left in the persistence context.
     *
     * @param id Internal ID of the Circle
     * @return The locked Circle, as committed, or null if it is gone
     * @throws EntityNotFoundException if the Circle is in the persistence
     *                                 context and its row is gone; this is not
     *                                 translated, as {@link #lockCircle} does
     */
    public CircleEntity findAndLockCircle(final long id) {
        guarded("findAndLockCircle");
        final CircleEntity circle = entityManager.find(CircleEntity.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (circle != null) {
            refresh(circle);
        }
        return circle;
    }

    /**
     * Locks, until the transaction ends, what only one stone of a PostgreSQL
     * database may do at a time: the first setup of the MasterKey (RUNTIME.md,
     * "The one order"). The stone which comes second waits for the first to
     * commit, and finds what it stored. On H2, which has one stone, nothing is
     * locked.
     */
    public void lockSetup() {
        entityManager.unwrap(Session.class).doWork(connection -> {
            if ("PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                try (java.sql.Statement statement = connection.createStatement()) {
                    statement.execute("SELECT pg_advisory_xact_lock(" + SETUP_LOCK + ')');
                }
            }
        });
    }

    /**
     * Locks the row of a Member by its internal ID, if it is still there.
     * Members are locked before Circles (a Member who leaves, is invalidated
     * or changes takes its own row first, then its Circles); one deleted
     * while this waited gives false. The lock is the strongest, so the Session
     * of a login waits for a new passphrase. Nothing is read, the caller does.
     *
     * @param id Internal ID of the Member
     * @return Whether the Member is there, and locked
     */
    public boolean lockMemberIfThere(final long id) {
        guarded("lockMemberIfThere");
        Turnstile.MEMBERS.pass(entityManager, id);

        return lockOneOfManyMembers(id);
    }

    /**
     * As {@link #lockMemberIfThere}, but alone in the queue (see {@link Turnstile}), so the Member can't keep it off
     * with writes which hold the row one over the other: for the end of an account and a change of its role. The
     * transaction has no lock yet, and hasn't held the row of this Member before.
     *
     * @param id    Internal ID of the Member
     * @param queue How long it waits for the queue, in milliseconds; what is locked afterwards has the ordinary wait
     * @return Whether the Member is there, and locked
     */
    public boolean lockMemberAloneIfThere(final long id, final long queue) {
        guarded("lockMemberAloneIfThere");
        limitLockWait(queue);
        Turnstile.MEMBERS.take(entityManager, id);
        limitLockWait(LockTimeout.millis());

        return lockOneOfManyMembers(id);
    }

    /**
     * As {@link #lockMemberIfThere}, without the queue: for many Members, none of which is held later (see {@link Turnstile}).
     *
     * @param id Internal ID of the Member
     * @return Whether the Member is there, and locked
     */
    public boolean lockOneOfManyMembers(final long id) {
        guarded("lockOneOfManyMembers");
        entityManager.flush();
        return !entityManager.createNativeQuery("SELECT id FROM eds_members WHERE id = ? FOR UPDATE")
                .setParameter(1, id)
                .getResultList()
                .isEmpty();
    }

    /**
     * Locks the row of the Member at the root of a chain of invitations, if it is still there. Nothing of it
     * is written, so on PostgreSQL the lock is the weaker one, which a login of the Member passes.
     *
     * @param id Internal ID of the Member
     * @return Whether the Member is there, and locked
     */
    public boolean lockChainRootIfThere(final long id) {
        guarded("lockChainRootIfThere");
        Turnstile.MEMBERS.pass(entityManager, id);
        entityManager.flush();
        return !entityManager.createQuery("select m from MemberEntity m where m.id = :id", MemberEntity.class)
                .setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList()
                .isEmpty();
    }

    /**
     * The public key of a Member as it is committed now, read without loading the Member: a request whose Member had new
     * keys made meanwhile compares it with the key it holds. Nothing is locked.
     *
     * @param id Internal ID of the Member
     * @return The armored public key, or null if the Member is gone
     */
    public String committedPublicKey(final long id) {
        guarded("committedPublicKey");
        final List<String> found = entityManager.createQuery("select m.publicKey from MemberEntity m where m.id = :id", String.class)
                .setParameter("id", id)
                .getResultList();

        return found.isEmpty() ? null : found.getFirst();
    }

    /**
     * Holds the row of a Member until the end of the transaction, shared (a
     * change of its role waits for the commit), and reads it anew, if it is
     * still there. Members come before Circles in the order of the locks, so
     * it is held before any Circle is locked. What this transaction has to
     * write is written first.
     *
     * @param member The Member, as read before
     * @return Whether its row is still there; if so, the entity is as committed now
     */
    public boolean holdMemberIfThere(final MemberEntity member) {
        guarded("holdMemberIfThere");
        Turnstile.MEMBERS.pass(entityManager, member.getId());
        entityManager.flush();
        final boolean there = !entityManager.createQuery("select m from MemberEntity m where m.id = :id", MemberEntity.class)
                .setParameter("id", member.getId())
                .setLockMode(LockModeType.PESSIMISTIC_READ)
                .getResultList()
                .isEmpty();
        if (there) {
            entityManager.refresh(member);
        }

        return there;
    }

    /**
     * Holds the row of a Trustee until the end of the transaction, shared
     * (a removal or a change of its level waits for the commit), and reads it
     * anew, if it is still there. What this transaction has to write is
     * written first, but for the stored bytes of the Circles, which are written
     * after the hold: a write of content holds the Trustee row after its content
     * and object rows and before the stored bytes, and a write of an entry takes
     * it under the lock of the Trustee's Circle, before its rows.
     *
     * <p>The query has no join fetch of the keys: it holds a lock, which PostgreSQL refuses on the
     * nullable side of an outer join, and the Trustee is in the persistence context already.</p>
     *
     * @param trustee The Trustee, as read before
     * @return Whether its row is still there; if so, the entity is as committed now
     */
    public boolean holdTrusteeIfThere(final TrusteeEntity trustee) {
        guarded("holdTrusteeIfThere");
        Turnstile.TRUSTEES.pass(entityManager, trustee.getId());
        entityManager.flush();
        final boolean there = !entityManager.createQuery(TRUSTEE_BY_ID, TrusteeEntity.class)
                .setParameter("id", trustee.getId())
                .setLockMode(LockModeType.PESSIMISTIC_READ)
                .getResultList()
                .isEmpty();
        if (there) {
            entityManager.refresh(trustee);
        }

        return there;
    }

    /**
     * Locks the row of a Trustee which is written afterwards, and reads it anew, if it is still there.
     *
     * <p>The lock is a query of its own: a {@code find} or {@code refresh} of a Trustee with a lock
     * reads the row before it locks it, and puts what was committed between the two into the entity
     * without the check of its seal.</p>
     *
     * @param trustee The Trustee, as read before
     * @return Whether its row is still there; if so, the entity is as committed now
     */
    public boolean lockTrusteeIfThere(final TrusteeEntity trustee) {
        guarded("lockTrusteeIfThere");
        Turnstile.TRUSTEES.pass(entityManager, trustee.getId());

        return lockOneOfManyTrustees(trustee);
    }

    /**
     * As {@link #lockTrusteeIfThere}, without the queue: for many Trustees, none of which is held later, under the lock of
     * their Circles, so those who do it come one after the other (see {@link Turnstile}).
     *
     * @param trustee The Trustee, as read before
     * @return Whether its row is still there; if so, the entity is as committed now
     */
    public boolean lockOneOfManyTrustees(final TrusteeEntity trustee) {
        guarded("lockOneOfManyTrustees");
        entityManager.flush();
        final boolean there = !entityManager.createQuery(TRUSTEE_BY_ID, TrusteeEntity.class)
                .setParameter("id", trustee.getId())
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList()
                .isEmpty();
        if (there) {
            entityManager.refresh(trustee);
        }

        return there;
    }

    /**
     * As {@link #lockOneOfManyTrustees} for all the Trustees of a Member, in the order of their IDs, with one flush for all:
     * each checks everything which is loaded, so one for each row grew with the square of them.
     *
     * @param trustees The Trustees, as read before
     * @return Those whose row is still there, as committed now
     */
    public List<TrusteeEntity> lockManyTrustees(final Collection<TrusteeEntity> trustees) {
        guarded("lockManyTrustees");
        entityManager.flush();
        final List<TrusteeEntity> there = new ArrayList<>();
        for (final TrusteeEntity trustee : trustees.stream().sorted(Comparator.comparing(TrusteeEntity::getId)).toList()) {
            if (!entityManager.createQuery(TRUSTEE_BY_ID, TrusteeEntity.class)
                    .setParameter("id", trustee.getId())
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .setFlushMode(FlushModeType.COMMIT)
                    .getResultList()
                    .isEmpty()) {
                entityManager.refresh(trustee);
                there.add(trustee);
            }
        }

        return there;
    }

    /**
     * Locks the rows of several Circles, in the order of their IDs, and reads each anew under its lock, with one flush for
     * all (see {@link #lockManyTrustees}). A Circle which was deleted while this waited for it is passed over.
     *
     * @param circles The Circles
     * @return Those whose row is still there, as committed now
     */
    public List<CircleEntity> lockCirclesWhichAreThere(final Collection<CircleEntity> circles) {
        guarded("lockCirclesWhichAreThere");
        entityManager.flush();
        final List<CircleEntity> there = new ArrayList<>();
        for (final CircleEntity circle : circles.stream().sorted(Comparator.comparing(CircleEntity::getId)).toList()) {
            if (!entityManager.createQuery("select c from CircleEntity c where c.id = :id", CircleEntity.class)
                    .setParameter("id", circle.getId())
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .setFlushMode(FlushModeType.COMMIT)
                    .getResultList()
                    .isEmpty()) {
                entityManager.refresh(circle);
                there.add(circle);
            }
        }

        return there;
    }

    /**
     * Locks the row of a Circle by its internal ID, if it is still there: a
     * Circle deleted while this waited for its lock gives false, so the
     * request can say so.
     *
     * @param id Internal ID of the Circle
     * @return Whether the Circle is there, and locked
     */
    public boolean lockCircleIfThere(final long id) {
        guarded("lockCircleIfThere");
        return !entityManager.createQuery("select c from CircleEntity c where c.id = :id", CircleEntity.class)
                .setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList()
                .isEmpty();
    }

    /**
     * Locks the rows of several Circles, in the order of their IDs, so two
     * transactions which lock some of the same never wait for each other.
     * What was changed before is written once, as the loop changes nothing.
     *
     * @param circles The Circles
     * @throws EDSException SERVICE_BUSY if a Circle was deleted while this
     *                      waited for its lock: the callers name no Circle,
     *                      and a new request works without it
     */
    public void lockCircles(final Collection<CircleEntity> circles) {
        guarded("lockCircles");
        entityManager.flush();
        circles.stream()
                .collect(Collectors.toMap(CircleEntity::getId, Function.identity(), (a, b) -> a, TreeMap::new))
                .values()
                .forEach(circle -> {
                    try {
                        entityManager.refresh(circle, LockModeType.PESSIMISTIC_WRITE);
                    } catch (EntityNotFoundException e) {
                        throw new EDSException(ReturnCode.SERVICE_BUSY, "A Circle of the account was deleted at the same moment; try again.", e);
                    }
                });
    }

    /**
     * Locks the rows of a Circle which its writes hold until their commit,
     * as the deletion of the Circle takes them before it deletes the Trustee
     * rows: first the content rows of all its Data Objects, then the rows of
     * the Data Objects and folders, each in the order of their IDs (on
     * PostgreSQL; H2 locks in the order it finds them), until the end of the
     * transaction. A write holds its content rows, then the row of its Data
     * Object (or a key share of it, or of its folder, for a row it adds), and
     * then its Trustee row and the stored bytes (RUNTIME.md, "The one order"), so the deletion
     * waits for the writes which hold some of them, and the writes which come
     * later wait for the deletion, holding none. Except for two: the first
     * content of a Data Object has no row which could be locked before it is
     * there, and an add of a Data Object or folder has a key share of the Circle's row, by the foreign
     * key, when it waits for its folder, and the deletion waits for that key
     * share when it deletes the Circle. PostgreSQL ends one of the two after
     * about a second, and it is answered as busy; nothing is lost. The locks are exclusive ({@code FOR UPDATE}), so they wait for
     * the key share which a row added to a Data Object or folder holds.
     *
     * @param circle The Circle
     */
    public void lockRowsOfCircle(final CircleEntity circle) {
        guarded("lockRowsOfCircle");
        entityManager.flush();
        // An update with data which was waited for may have put a new content row in place of the one it deleted. A row which
        // was there and is not among the locked ones is gone, so they are looked for again until all which were there are locked.
        boolean complete;
        do {
            final List<?> there = entityManager.createNativeQuery("SELECT id FROM eds_data WHERE metadata_id IN (SELECT id FROM eds_metadata WHERE circle_id = ?)")
                    .setParameter(1, circle.getId())
                    .getResultList();
            final List<?> locked = entityManager.createNativeQuery(LOCK_CONTENT_OF_CIRCLE)
                    .setParameter(1, circle.getId())
                    .getResultList();
            complete = new HashSet<>(locked).containsAll(there);
        } while (!complete);
        entityManager.createNativeQuery("SELECT id FROM eds_metadata WHERE circle_id = ? ORDER BY id FOR UPDATE")
                .setParameter(1, circle.getId())
                .getResultList();
    }

    /**
     * Deletes the content of all Data Objects of a Circle, before the Circle
     * itself and its Circle Secrets are deleted. Each content row goes before
     * its parts, which the database deletes with it (a bulk delete of the
     * entity would take the parts first): the rotation of the Circle Secret
     * holds a content row while it replaces its parts, so each would wait for
     * the other. The rows are locked first, in the order of their IDs (on
     * PostgreSQL; H2 locks in the order it finds them), so two transactions
     * which each hold some of them wait in one direction only.
     *
     * @param circle The Circle
     */
    public void deleteContentOfCircle(final CircleEntity circle) {
        guarded("deleteContentOfCircle");
        entityManager.flush();
        entityManager.createNativeQuery(LOCK_CONTENT_OF_CIRCLE)
                .setParameter(1, circle.getId())
                .getResultList();
        entityManager.createNativeQuery("DELETE FROM eds_data WHERE metadata_id IN (SELECT id FROM eds_metadata WHERE circle_id = ?)")
                .setParameter(1, circle.getId())
                .executeUpdate();
    }

    /**
     * Deletes a Circle, whose Trustees and content are deleted already; the
     * database takes its Circle Secrets, folders, features and invitations
     * with it.
     *
     * @param circle The Circle
     */
    public void deleteCircle(final CircleEntity circle) {
        entityManager.flush();
        entityManager.detach(circle);
        entityManager.createQuery("delete from CircleEntity c where c.id = :id")
                .setParameter("id", circle.getId())
                .executeUpdate();
    }

    /**
     * Pending invitations into the Circle are deleted when its Circle Secret is rotated (they can't be
     * sealed anew without the invitation's token), and when a Member who may have issued them leaves the
     * Circle: a Trustee is removed or leaves, an Administrator is lowered, or a Member is deleted or
     * invalidated (the issuer knows the token, and a row does not name its issuer, so all the Circle's
     * rows go).
     *
     * @param circle The Circle
     * @return How many were deleted
     */
    public int deleteInvitations(final CircleEntity circle) {
        return deleteInvitations(List.of(circle));
    }

    /**
     * As {@link #deleteInvitations(CircleEntity)}, for many Circles, with a statement for each group of them.
     *
     * @param circles The Circles
     * @return How many were deleted
     */
    public int deleteInvitations(final List<CircleEntity> circles) {
        int deleted = 0;
        for (int from = 0; from < circles.size(); from += CIRCLES_AT_ONCE) {
            deleted += entityManager.createQuery("delete from InvitationEntity i where i.circle in :circles")
                    .setParameter("circles", circles.subList(from, Math.min(circles.size(), from + CIRCLES_AT_ONCE)))
                    .executeUpdate();
        }

        return deleted;
    }

    /**
     * Reads the entity anew from the database, e.g. after the row of its
     * Circle was locked, so it shows what was committed until then. What
     * this transaction changed is written first, so it isn't lost.
     *
     * @param entity The entity
     * @param <E>    Entity type
     */
    public <E extends EDSEntity> void refresh(final E entity) {
        entityManager.flush();
        entityManager.refresh(entity);
    }

    /**
     * Deletes an entity. The database deletes the content of a Data Object
     * with it (ON DELETE CASCADE), which the code doesn't see, so what is
     * still stored for it is taken from its Circle's total first. The
     * callers delete the content before, so normally there is nothing left.
     * The row of a Data Object is locked before its stored length is read, so
     * content which is being written to it is committed and counted; the caller
     * takes the rows of the content first (the order of the locks), which this
     * can't restore.
     *
     * @param entity The entity
     * @param <E>    Entity type
     */
    public <E extends EDSEntity> void delete(final E entity) {
        if ((entity instanceof MetadataEntity metadata) && (metadata.getId() != null)) {
            // A row which is gone isn't counted: the remove below is then answered as a conflict.
            if (lockMetadata(metadata)) {
                changeStoredBytes(metadata.getCircle().getId(), -storedLengthOfObject(metadata.getId()));
                changeObjects(metadata.getCircle().getId(), -1);
            }
        } else if ((entity instanceof DataEntity data) && (data.getId() != null)) {
            changeStoredBytes(data.getMetadata().getCircle().getId(), -storedLengthOfData(data.getId()));
        }
        entityManager.remove(entity);
    }

    // =========================================================================
    // The stored bytes of each Circle (RUNTIME.md, "The storage ceiling")
    // -------------------------------------------------------------------------
    // eds_circle_storage.stored_bytes is the sum of part_length of the parts
    // of the Circle's objects, and object_count the number of its objects (the
    // rows of eds_metadata, and the weight of the Circle itself); the ceiling
    // counts SchemaManager.OBJECT_BYTES for each of them on top of the bytes.
    // Both change in the same transaction as the rows they count, and only by
    // a statement which adds to them: the entities have no
    // version, so reading, adding and saving it would lose a change made
    // meanwhile. It isn't part of CircleEntity, so a save of the Circle can't
    // write an old value back.
    //   The statement holds the Circle's row of eds_circle_storage until the
    // commit, so writes to one Circle wait for each other there; never for
    // the row of eds_circles, which the delete of a Circle locks first (see
    // the schema). A request which writes content holds its changes until
    // its Trustee rows are held (the Trustee row comes before the stored
    // bytes for every writer, RUNTIME.md, "The one order"), to keep that
    // wait short and after the Trustee row, and writes them in the order of
    // the Circles' IDs, so two moves between the same two Circles can't each
    // hold one and wait for the other.
    // =========================================================================

    /**
     * Changes the stored bytes of a Circle. The change is written at once,
     * unless the changes are held (see {@link #holdStoredBytes()}).
     *
     * @param circleId Internal ID of the Circle
     * @param bytes    Bytes added, negative for bytes removed
     */
    public void changeStoredBytes(final long circleId, final long bytes) {
        change(circleId, bytes, 0);
    }

    /**
     * Changes the number of objects of a Circle, in the same statement and the same order as its stored bytes, and
     * held as they are.
     *
     * @param circleId Internal ID of the Circle
     * @param objects  Objects added, negative for objects removed
     */
    public void changeObjects(final long circleId, final long objects) {
        change(circleId, 0, objects);
    }

    private void change(final long circleId, final long bytes, final long objects) {
        if ((bytes != 0) || (objects != 0)) {
            final StorageChange change = storedBytesChanges.computeIfAbsent(circleId, _ -> new StorageChange());
            change.add(bytes, objects);
            if (!storedBytesHeld) {
                writeStoredBytes();
            }
        }
    }

    /**
     * Holds the changes of the stored bytes and objects until {@link #writeStoredBytes()},
     * e.g. while content is streamed after its thumbnails were deleted, or
     * for the two Circles of a move.
     */
    public void holdStoredBytes() {
        storedBytesHeld = true;
    }

    /**
     * Writes the changes of the stored bytes and objects, in the order of the Circles'
     * IDs, and ends a hold. A Circle which is gone meanwhile has no row to
     * change, and nothing to keep.
     */
    public void writeStoredBytes() {
        storedBytesHeld = false;
        for (final Map.Entry<Long, StorageChange> entry : storedBytesChanges.entrySet()) {
            final StorageChange change = entry.getValue();
            entityManager.createNativeQuery("UPDATE eds_circle_storage SET stored_bytes = stored_bytes + ?, object_count = object_count + ? WHERE circle_id = ?")
                    .setParameter(1, change.bytes)
                    .setParameter(2, change.objects)
                    .setParameter(3, entry.getKey())
                    .executeUpdate();
            storedBytesWritten += change.bytes;
            objectsWritten += change.objects;
        }
        storedBytesChanges.clear();
    }

    /**
     * What this DAO has changed the counted total by (the stored bytes and
     * the amount for each object), written and held, all Circles together:
     * positive if its transaction adds more than it removes.
     *
     * @return Counted bytes added, negative for bytes removed
     */
    public long storedBytesAdded() {
        return storedBytesWritten + (SchemaManager.OBJECT_BYTES * objectsWritten) + heldStoredBytes();
    }

    /** The changes of the stored bytes and objects which are held, all Circles together, counted. */
    private long heldStoredBytes() {
        long held = 0;
        for (final StorageChange change : storedBytesChanges.values()) {
            held += change.bytes + (SchemaManager.OBJECT_BYTES * change.objects);
        }

        return held;
    }

    /**
     * Locks, until the transaction ends, the last check of the storage
     * ceiling, so the writes which add content check the total one after
     * the other, each with what those before it committed. The rows of the
     * schema version are locked, which every stone has (as
     * {@link #lockForTheFirstAccount()} does, which only a stone without
     * accounts, and so without content, takes). It is taken after the
     * content is written, as the last lock of the transaction, so it is held
     * only until the commit, and a write which holds it waits for no other.
     */
    public void lockStoredBytes() {
        guarded("lockStoredBytes");
        entityManager.createQuery("select v from VersionEntity v order by v.id asc")
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
    }

    /**
     * The counted total of all Circles together, with the changes of this DAO
     * which are held: their stored bytes plus {@link SchemaManager#OBJECT_BYTES}
     * for each object. A row for each Circle is read, not the parts.
     *
     * @return Counted total
     */
    public long storedBytes() {
        final Object[] written = (Object[]) entityManager.createNativeQuery("SELECT COALESCE(SUM(stored_bytes), 0), COALESCE(SUM(object_count), 0) FROM eds_circle_storage")
                .getSingleResult();

        return ((Number) written[0]).longValue() + (SchemaManager.OBJECT_BYTES * ((Number) written[1]).longValue()) + heldStoredBytes();
    }

    /**
     * The stored length of the content of a Data Object, without reading it.
     *
     * @param metadataId Internal ID of the Data Object
     * @return Length of its parts, 0 if it has none
     */
    protected long storedLengthOfObject(final long metadataId) {
        return ((Number) entityManager.createNativeQuery("SELECT COALESCE(SUM(p.part_length), 0) FROM eds_data d "
                        + "JOIN eds_data_parts p ON p.data_id = d.id WHERE d.metadata_id = ?")
                .setParameter(1, metadataId)
                .getSingleResult()).longValue();
    }

    private long storedLengthOfData(final long dataId) {
        return ((Number) entityManager.createNativeQuery("SELECT COALESCE(SUM(part_length), 0) FROM eds_data_parts WHERE data_id = ?")
                .setParameter(1, dataId)
                .getSingleResult()).longValue();
    }

    /**
     * Ends one Session.
     *
     * @param session The Session to end
     */
    public void removeSession(final SessionEntity session) {
        entityManager.remove(session);
    }

    /**
     * Ends the oldest Sessions of a Member when a login makes room for its own, by one statement:
     * a Session which another login ended meanwhile is no failure. The pending changes are written
     * first, so the new Session row of the login (which names the Member row) is sent before
     * a Session row is deleted: a writer which holds the Member row and ends its Sessions then
     * meets this login at the Member row, not at a Session row which this login holds.
     *
     * @param sessions The Sessions to end, as read before the new one was saved
     */
    public void removeOldSessions(final List<SessionEntity> sessions) {
        entityManager.flush();
        entityManager
                .createNamedQuery("session.removeByIds")
                .setParameter("ids", sessions.stream().map(SessionEntity::getId).toList())
                .executeUpdate();
        sessions.forEach(entityManager::detach);
    }

    /**
     * Ends all Sessions of a Member (BEHAVIOUR.md, "Sessions and download
     * tokens").
     *
     * @param member The Member, who may be new and not yet saved
     */
    public void removeSessions(final MemberEntity member) {
        member.setSessionExpire(null);
        if (member.getId() != null) {
            entityManager
                    .createNamedQuery("session.removeByMember")
                    .setParameter(MEMBER, member)
                    .executeUpdate();
        }
    }

    /**
     * The Sessions of a Member, the one which expires first at the top.
     *
     * @param member The Member
     * @return Their Sessions
     */
    public List<SessionEntity> findSessions(final MemberEntity member) {
        return entityManager
                .createNamedQuery("session.findByMember", SessionEntity.class)
                .setParameter(MEMBER, member)
                .getResultList();
    }

    /**
     * <p>Reads the Trustee rows of the Member in the Circle, which checks
     * their seals. The queries which find an object of a Circle for a Member
     * use the Trustee row only to say that the Member belongs to the Circle:
     * they return no Trustee, so nothing checks it. A row which someone put
     * into the database, or changed, would give access; this reads it, and
     * fails for such a row.</p>
     *
     * @param memberId The internal Id of the Member
     * @param circleId The internal Id of the Circle
     */
    protected final void verifyMembership(final Long memberId, final Long circleId) {
        entityManager.createNamedQuery("trustee.findByMemberIdAndCircleId", TrusteeEntity.class)
                .setParameter("mid", memberId)
                .setParameter("cid", circleId)
                .getResultList();
    }

    /**
     * Reads all Trustee rows of the Member, as {@link #verifyMembership}.
     *
     * @param memberId The internal Id of the Member
     */
    protected final void verifyMemberships(final Long memberId) {
        entityManager.createNamedQuery("trustee.findByMemberId", TrusteeEntity.class)
                .setParameter("mid", memberId)
                .getResultList();
    }

    public MemberEntity findMemberByName(final String name) {
        final Query query = entityManager
                .createNamedQuery("member.findByName")
                .setParameter(NAME_LOWER, CaseFolding.of(name));

        return findSingleRecord(query);
    }

    /**
     * The account whose name looks like the given name ({@link NameForms#skeleton(String)}): the same
     * account when the names are the same but for case, another when it is a look-alike. Its seal is checked.
     *
     * @param name The name, as stored (trimmed)
     * @return The account, or null if no account looks like it
     */
    public MemberEntity findMemberBySkeleton(final String name) {
        final Query query = entityManager
                .createNamedQuery("member.findBySkeleton")
                .setParameter("nameSkeleton", NameForms.skeleton(name));

        return findSingleRecord(query);
    }

    /**
     * The Stone Administrator: the account which is marked so in its sealed
     * row. The database holds the mark unique; the seal of the row which is
     * loaded is checked.
     *
     * @return The Stone Administrator, or null on a stone without one
     */
    public MemberEntity findStoneAdministrator() {
        final List<MemberEntity> found = entityManager
                .createNamedQuery("member.findStoneAdministrator", MemberEntity.class)
                .setMaxResults(1)
                .getResultList();

        return found.isEmpty() ? null : found.getFirst();
    }

    /**
     * The name of the Stone Administrator in the form names are compared in
     * ({@code name_lower}, see {@link CaseFolding}), if it has the role, read
     * as a column and not as an entity: the seal of a row can't be checked
     * before the MasterKey is known, and this is read while the stone is
     * locked. It only decides whose passphrase the work is spent on; the
     * account which is then authenticated is loaded and checked.
     *
     * @return The folded name of the Stone Administrator, or null if there is none or it isn't an Administrator
     */
    public String findStoneAdministratorFoldedName() {
        final List<?> found = entityManager.createNamedQuery("member.stoneAdministratorAccount").getResultList();
        if (found.isEmpty()) {
            return null;
        }
        final Object[] row = (Object[]) found.getFirst();

        return (row[1] == MemberRole.ADMIN) ? (String) row[0] : null;
    }

    /**
     * The checksums are not having any uniqueness assigned to them, meaning
     * that there may exist multiple checksums with the same value - but as
     * all checksums are short-lived (hours), the problem is ignored.
     *
     * @param checksum Checksum of a Member SessionKey
     * @return MemberEntity with a matching SessionKey checksum
     */
    public SessionEntity findSessionByChecksum(final String checksum) {
        final Query query = entityManager
                .createNamedQuery("session.findByChecksum")
                .setParameter("checksum", checksum);

        return findSingleRecord(query);
    }

    public MemberEntity findMemberByNameAndCircleId(final String name, final String externalCircleId) {
        final MemberEntity found = findMemberByNameAndCircleIdOrNull(name, externalCircleId);

        if (found == null) {
            throw new EDSException(ReturnCode.IDENTIFICATION_WARNING,
                    "No Trustee information found for member '" + name + "' and circle '" + externalCircleId + "'.");
        }

        return found;
    }

    /**
     * The Member of the given name, if it is a Trustee of the Circle.
     *
     * @param name             The name of the account
     * @param externalCircleId The external Id of the Circle
     * @return The Member, or null if it is no Trustee of the Circle
     */
    public MemberEntity findMemberByNameAndCircleIdOrNull(final String name, final String externalCircleId) {
        final Query query = entityManager
                .createNamedQuery("trustee.findByNameAndCircle")
                .setParameter(NAME_LOWER, CaseFolding.of(name))
                .setParameter(EXTERNAL_CIRCLE_ID, externalCircleId);
        // The Trustee row is what is found, so its seal is checked, and the Member comes with it.
        final List<TrusteeEntity> found = findList(query);

        return found.isEmpty() ? null : found.getFirst().getMember();
    }

    public List<TrusteeEntity> findTrusteesByMember(final MemberEntity member, final Set<TrustLevel> permissions) {
        final Query query = entityManager
                .createNamedQuery("trust.findByMember")
                .setParameter(MEMBER, member)
                .setParameter("permissions", permissions);

        return findList(query);
    }

    public List<TrusteeEntity> findTrusteesByMemberAndCircle(final MemberEntity member, final String externalCircleId, final Set<TrustLevel> permissions) {
        final Query query = entityManager
                .createNamedQuery("trust.findByMemberAndExternalCircleId")
                .setParameter(MEMBER, member)
                .setParameter(EXTERNAL_CIRCLE_ID, externalCircleId)
                .setParameter("permissions", permissions);

        return findList(query);
    }

    public CircleEntity findCircleByName(final String name) {
        final Query query = entityManager
                .createNamedQuery("circle.findByName")
                .setParameter(NAME_LOWER, CaseFolding.of(name));

        return findSingleRecord(query);
    }

    /**
     * The Circle whose name looks like the given name ({@link NameForms#skeleton(String)}).
     *
     * @param name The name, as stored (trimmed)
     * @return The Circle, or null if no Circle looks like it
     */
    public CircleEntity findCircleBySkeleton(final String name) {
        final Query query = entityManager
                .createNamedQuery("circle.findBySkeleton")
                .setParameter("nameSkeleton", NameForms.skeleton(name));

        return findSingleRecord(query);
    }

    public List<DataTypeEntity> findAllTypes() {
        final Query query = entityManager.createNamedQuery("type.findAll");

        return findList(query);
    }

    /**
     * Finds a unique DataType in the system. If none exists, or it is not
     * possible to find a unique record, then an Exception is thrown.
     *
     * @param name Name of the DataType to find
     * @return Found DataType Entity
     * @throws EDSException if no unique value could be found
     */
    public DataTypeEntity findDataTypeByName(final String name) {
        final Query query = entityManager
                .createNamedQuery("type.findByName")
                .setParameter("name", name);

        return findSingleRecord(query);
    }

    public long countDataTypeUsage(final DataTypeEntity dataType) {
        final Query query = entityManager
                .createNamedQuery("type.countUsage")
                .setParameter("type", dataType);

        return (long) query.getSingleResult();
    }

    public List<TrusteeEntity> findTrusteesByCircle(final String externalCircleId) {
        final Query query = entityManager
                .createNamedQuery("trustee.findByExternalCircleId")
                .setParameter(EXTERNAL_CIRCLE_ID, externalCircleId);

        return findList(query);
    }

    public TrusteeEntity findTrusteeByCircleAndMember(final String externalCircleId, final String externalMemberId) {
        final Query query = entityManager
                .createNamedQuery("trustee.findByCircleAndMember")
                .setParameter("ecid", externalCircleId)
                .setParameter("emid", externalMemberId);

        return findSingleRecord(query);
    }

    public SettingEntity findSettingByName(final String name) {
        final Query query = entityManager
                .createNamedQuery("setting.findByName")
                .setParameter("name", name);

        return findSingleRecord(query);
    }

    public EntityManager getEntityManager() {
        return entityManager;
    }

    /**
     * Detaches the entity from the persistence context, so later changes
     * made directly via JDBC aren't overwritten by a flush.
     *
     * @param entity Entity to detach
     */
    public void detach(final EDSEntity entity) {
        entityManager.detach(entity);
    }

    /**
     * Finds the current MasterKey record, i.e. the active one with the highest
     * version, or null if no MasterKey was set up yet.
     *
     * @return Current MasterKey record, or null
     */
    public MasterKeyEntity findCurrentMasterKey() {
        final Query query = entityManager
                .createNamedQuery("masterkey.findCurrent")
                .setMaxResults(1);

        return findSingleRecord(query);
    }

    /**
     * Finds the MasterKey which is replacing the current one, if a replacement is under way.
     *
     * @return The record, or null if none is
     */
    public MasterKeyEntity findNextMasterKey() {
        final Query query = entityManager
                .createNamedQuery("masterkey.findNext")
                .setMaxResults(1);

        return findSingleRecord(query);
    }

    /**
     * The invitations of a chain of invited Members which are pending, at a time.
     *
     * @param root The Member at the root of the chain
     * @param now  The time
     * @return The number of pending invitations
     */
    public long countPendingInvitationsOfChain(final long root, final LocalDateTime now) {
        return entityManager.createQuery("select count(m) from MemberEntity m where m.invitedBy = :root and m.invitationExpire > :now", Long.class)
                .setParameter("root", root)
                .setParameter("now", now)
                .getSingleResult();
    }

    /**
     * The invitations made by a chain of invited Members (accepted or not) since a time.
     *
     * @param root  The Member at the root of the chain
     * @param since The start of the window
     * @return The number of accounts invited since then
     */
    public long countInvitationsOfChainSince(final long root, final LocalDateTime since) {
        return entityManager.createQuery("select count(m) from MemberEntity m where m.invitedBy = :root and m.invitedAt >= :since", Long.class)
                .setParameter("root", root)
                .setParameter(SINCE, since)
                .getSingleResult();
    }

    /**
     * The accounts of invitations which were not accepted, and have not expired.
     *
     * @return The Members
     */
    public List<MemberEntity> findPendingInvitations() {
        return entityManager.createQuery("select m from MemberEntity m where m.privateKey = :marker and m.invitationExpire > :now order by m.id", MemberEntity.class)
                .setParameter("marker", CredentialType.INVITATION.name())
                .setParameter("now", Utilities.newDate())
                .getResultList();
    }

    /**
     * Ends every Session: they are sealed with the MasterKey which is replaced.
     *
     * @return How many there were
     */
    public int removeAllSessions() {
        return entityManager.createQuery("delete from SessionEntity").executeUpdate();
    }

    /**
     * Ends the Sessions whose copy of the private keys is not sealed with the given version of the MasterKey: those
     * which a login wrote with the older one behind the take-over.
     *
     * @param header The first characters of every value which the version sealed ({@code MasterKey.headerOf})
     * @return How many there were
     */
    public int removeSessionsNotSealedWith(final String header) {
        return entityManager.createQuery("delete from SessionEntity s where s.crypto not like :header")
                .setParameter("header", header + '%')
                .executeUpdate();
    }

    /**
     * Finds every MasterKey record, the highest version first.
     *
     * @return The records of all versions the database has had
     */
    public List<MasterKeyEntity> findAllMasterKeys() {
        return entityManager.createNamedQuery("masterkey.findAllByVersion", MasterKeyEntity.class).getResultList();
    }

    // =========================================================================
    // Authentication attempt limits
    // -------------------------------------------------------------------------
    // The columns failed_logins, first_failed_at and locked_until of
    // eds_members are only read and written here, by single statements, and
    // are not part of MemberEntity: so a request which saves its Member can't
    // write an old count back, and attempts at the same moment can't
    // overwrite each other's count, as each statement locks the row while it
    // changes it.
    // =========================================================================

    /**
     * <p>Counts an attempt at the passphrase of an account, before it is
     * checked, and locks the account when the count reaches the limit. The
     * window starts anew when there is none, when it has passed, or after a
     * lock which has ended. An attempt while the account is locked isn't
     * counted, and doesn't extend the lock.</p>
     *
     * <p>The first statement locks the row, so an attempt at the same moment
     * waits until this one is committed, and then counts on top of it, or
     * finds the account locked.</p>
     *
     * @param memberId    The internal Id of the account
     * @param now         The time of the attempt
     * @param windowStart Attempts before this time are outside the window
     * @param max         The number of attempts which locks the account
     * @param lockedUntil Until when the account is then locked
     * @return True if the passphrase may be tried, false if the account is
     * locked
     */
    public boolean beginAttempt(final long memberId, final LocalDateTime now, final LocalDateTime windowStart, final int max, final LocalDateTime lockedUntil) {
        // The statements go through the driver with the times bound as they are, so the digits of the stone's UTC
        // clock are stored whatever the zone of the JVM: a JPA native query binds them through that zone, which
        // does not have the hour it skips in spring. A native query flushes first, doWork does not.
        entityManager.flush();
        final boolean[] counted = {false};
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (PreparedStatement count = connection.prepareStatement(
                    "update eds_members set" +
                    "  failed_logins = case when (first_failed_at is null) or (first_failed_at < ?)" +
                    "                            or (locked_until is not null)" +
                    "                       then 1 else failed_logins + 1 end," +
                    "  first_failed_at = case when (first_failed_at is null) or (first_failed_at < ?)" +
                    "                              or (locked_until is not null)" +
                    "                         then ? else first_failed_at end," +
                    "  locked_until = null " +
                    "where id = ?" +
                    "  and ((locked_until is null) or (locked_until <= ?))")) {
                bind(count, windowStart, windowStart, now, memberId, now);
                counted[0] = count.executeUpdate() > 0;
            }
            if (counted[0]) {
                try (PreparedStatement lock = connection.prepareStatement(
                        "update eds_members set locked_until = ? " +
                        "where id = ?" +
                        "  and failed_logins >= ?")) {
                    bind(lock, lockedUntil, memberId, max);
                    lock.executeUpdate();
                }
            }
        });

        return counted[0];
    }

    /** Binds the values by their place: a time as it is (no zone), a number as a number. */
    private static void bind(final PreparedStatement statement, final Object... values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            switch (values[i]) {
                case LocalDateTime time -> statement.setObject(i + 1, time);
                case Long number -> statement.setLong(i + 1, number);
                case Integer number -> statement.setInt(i + 1, number);
                default -> throw new IllegalArgumentException("No binding for " + values[i].getClass().getName());
            }
        }
    }

    /**
     * Clears the count of attempts, and a lock: after an accepted passphrase,
     * which proves the account's owner, and when the account gets a new
     * passphrase. Nothing is written when there is nothing to clear.
     *
     * @param memberId The internal Id of the account
     */
    public void clearFailedLogins(final long memberId) {
        entityManager.createNativeQuery(
                        "update eds_members set failed_logins = 0, first_failed_at = null, locked_until = null " +
                        "where id = :id" +
                        "  and ((failed_logins <> 0) or (first_failed_at is not null) or (locked_until is not null))")
                .setParameter("id", memberId)
                .executeUpdate();
    }

    /**
     * Lets those who come to a stone without accounts in one at a time,
     * until the transaction ends: the row of the schema version, which
     * every stone has, is locked for it. What is locked says nothing; it
     * is a row which is there before any account is.
     */
    public void lockForTheFirstAccount() {
        entityManager.createQuery("select v from VersionEntity v order by v.id asc")
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
    }

    /**
     * The account whose passphrase costs most to check: the most PBKDF2
     * iterations, of the accounts whose rows hold. A name which has no
     * account takes as much work as that, so what an account costs is no way
     * to tell whether a name is one, also after the setting of the iterations
     * was changed (older accounts keep the iterations they were made with).
     * An account with an invitation pending is one: its row is made with the
     * setting of the day, so a refusal of its name derives at that count, and
     * so does every other (an invitation which expired and was not swept yet
     * counts too).
     *
     * <p>The rows are not checked when they are found, and the first of the
     * few with the highest cost which pass the check of a load (the seal and
     * the bounds of the values) is the answer: a row which was changed with
     * SQL, to cost more or in any other way, neither stops the answer nor sets
     * the work. All of the few are checked (it is a few microseconds, and no
     * oracle), and the rows which fail are let go of, so the context holds
     * nothing which was not checked, and no exception marks the transaction
     * for rollback. A row which fails and was changed in this context before
     * the call loses its change: the callers call it before they change
     * anything.</p>
     *
     * @return The account, null on a stone without accounts, or where no account is whole
     */
    public MemberEntity findMemberOfHighestPasswordCost() {
        final List<MemberEntity> found = new ArrayList<>(COST_CANDIDATES);
        RowSealListener.withoutCheck(() -> found.addAll(entityManager
                .createNamedQuery("member.findOfHighestPasswordCost", MemberEntity.class)
                .setParameter("max", Settings.MAX_PBE_ITERATIONS)
                .setMaxResults(COST_CANDIDATES)
                .getResultList()));
        MemberEntity costly = null;
        for (final MemberEntity candidate : found) {
            if (!holds(candidate)) {
                entityManager.detach(candidate);
            } else if (costly == null) {
                costly = candidate;
            }
        }

        return costly;
    }

    private static boolean holds(final MemberEntity member) {
        return member.isSealed() && member.isSane();
    }

    /**
     * The number of Circles of the stone, of which a stone without accounts
     * has none.
     *
     * @return The number of Circles
     */
    public Long countCircles() {
        return (Long) findSingleRecord(entityManager.createNamedQuery("circle.countCircles"));
    }

    public Long countMembers() {
        final Query query = entityManager.createNamedQuery("member.countMembers");
        final Object obj = findSingleRecord(query);

        return (Long) obj;
    }

    // =========================================================================
    // Internal Methods, handling the actual lookup to simplify error handling
    // =========================================================================

    /**
     * <p>Returns the first record matching the query. If no records are found,
     * a null is returned.</p>
     *
     * <p>This method is preferred to be used over the JPA Query method
     * {@link Query#getFirstResult()}, as it throws an exception if no result
     * was found. Rather than having Exception handling to deal with a fairly
     * common case - a null is returned so it can be dealt with in a better
     * way.</p>
     *
     * <p>The Java 8 {@link java.util.Optional} class was discarded, since all
     * it does is wrap the null in an Object, that as well requires a check.
     * This does not mean that the {@link java.util.Optional} class is useless,
     * only that in this case, it is simply not used as the null has a specific
     * meaning.</p>
     *
     * @param query JPA Query to run
     * @param <E>   Entity Type to return
     * @return First Entity matching Query or null
     */
    public static <E> E findSingleRecord(final Query query) {
        final List<E> found = findList(query);

        return found.isEmpty() ? null : found.getFirst();
    }

    /**
     * <p>Wrapper for the JPA {@link Query#getResultList()} method, as it may
     * (according to the specifications) return a null rather than an empty
     * list if no records could be found.</p>
     *
     * @param query JPA Query to execute
     * @param <E>   Entity Type to return a list if
     * @return List of found Entities or an empty list if none were found
     */
    public static <E> List<E> findList(final Query query) {
        try {
            final List<E> list = query.getResultList();

            // JPA does not specify the exact behavior of the getResultList()
            // call, hence if a null is returned, we're converting it into an
            // empty list. Which is always easier to deal with.
            return (list != null) ? list : new ArrayList<>(0);
        } catch (IllegalStateException | PersistenceException e) {
            if (ConflictFailures.isUnstorable(e)) {
                // A value of the request, which the database refuses: the request is wrong, not the database.
                throw new EDSException(ReturnCode.VERIFICATION_WARNING, ConflictFailures.UNSTORABLE, e);
            }
            final String busy = ConflictFailures.busyMessage(e);
            if (busy != null) {
                // A conflict with another request, or no free connection in the pool: busy, and nothing is told of the
                // database. Logged here, as the caller answers a failure of the query without a line above DEBUG.
                logBusy(e);
                throw new EDSException(ReturnCode.SERVICE_BUSY, busy, e);
            }
            // This should be and will hopefully remain unreachable code.
            throw new EDSException(ReturnCode.DATABASE_ERROR, "The database could not answer the query.", e);
        }
    }

    private static void logBusy(final RuntimeException failure) {
        // The class and a fixed word only: the text of the database can hold the values of a key.
        if (LOGGER.isInfoEnabled()) {
            LOGGER.info("The query was answered as busy, {}: {}", ConflictFailures.busyCause(failure), failure.getClass().getSimpleName());
        }
        LOGGER.debug("The query was answered as busy: {}", failure.getClass().getSimpleName());
    }
}
