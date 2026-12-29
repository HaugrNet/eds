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

import net.haugr.eds.core.features.EntryQuery;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.requests.DeclareFeatureRequest;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FeatureResponse;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.FeatureManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.ContentGate;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.features.FeatureEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>CDI Bean for the features (FEATURES.md) and final Error handling layer.
 * This is also the layer where transactions are controlled: every business
 * method runs in a transaction (REQUIRED). What a call changed is fired as
 * {@link FeatureEvent}s, which reach their observers once the transaction has
 * succeeded.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
@Transactional
public class FeatureBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(FeatureBean.class);
    /** The most entries of one request which are told as removed one by one. */
    static final int MAX_REMOVED_TOLD = 200;

    private final EntityManager entityManager;
    private final Settings settings;
    private final TransactionSynchronizationRegistry transactions;
    private final AuthLimitBean authLimit;
    private final WriteLimit writes;
    // What changed, for the socket; null outside CDI, unless a test listens.
    private Consumer<FeatureEvent> changes = null;

    public FeatureBean() {
        this(null, (Settings) null, null, null, null);
    }

    @Inject
    public FeatureBean(final EntityManager entityManager, final TransactionSynchronizationRegistry transactions, final Event<FeatureEvent> changes,
                       final AuthLimitBean authLimit, final WriteLimit writes) {
        this(entityManager, Settings.getInstance(), transactions, authLimit, writes);
        this.changes = changes::fire;
    }

    /**
     * For tests without CDI, where the listener is told at once.
     *
     * @param entityManager Entity Manager
     * @param settings      EDS Settings
     * @param listener      Is told what changed
     */
    public FeatureBean(final EntityManager entityManager, final Settings settings, final Consumer<FeatureEvent> listener) {
        this(entityManager, settings, (TransactionSynchronizationRegistry) null);
        this.changes = listener;
    }

    public FeatureBean(final EntityManager entityManager, final Settings settings) {
        this(entityManager, settings, (TransactionSynchronizationRegistry) null);
    }

    public FeatureBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions) {
        this(entityManager, settings, transactions, WriteLimit.permissive(transactions));
    }

    public FeatureBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions, final WriteLimit writes) {
        this(entityManager, settings, transactions, new AuthLimitBean(entityManager, settings), writes);
    }

    /**
     * The constructor of all: with the count of the attempts at a passphrase and the limit of the writes, which
     * the stone has once for all its Beans. The constructors without the limit, for the tests, count with one
     * which refuses nothing, so the tests also check that every write is counted.
     *
     * @param entityManager Entity Manager
     * @param settings      EDS Settings
     * @param transactions  The registry of the transactions of the container, or null
     * @param authLimit     The count of the attempts at a passphrase
     * @param writes        The limit of the writes in the write path
     */
    public FeatureBean(final EntityManager entityManager, final Settings settings, final TransactionSynchronizationRegistry transactions, final AuthLimitBean authLimit,
                       final WriteLimit writes) {
        this.entityManager = entityManager;
        this.settings = settings;
        this.transactions = transactions;
        this.authLimit = authLimit;
        this.writes = writes;
    }

    // =========================================================================
    // For the socket, which answers failures itself
    // =========================================================================

    public FeatureManager.Identity identify(final byte[] token) {
        return new FeatureManager(settings, entityManager).identify(token);
    }

    public Set<String> readableCircles(final byte[] token) {
        return new FeatureManager(settings, entityManager).readableCircles(token);
    }

    public long signal(final byte[] token, final String circleId, final String feature) {
        return new FeatureManager(settings, entityManager).signal(token, circleId, feature);
    }

    // =========================================================================
    // The features of the stone
    // =========================================================================

    public FeatureResponse features(final byte[] token) {
        return run(manager -> manager.features(token), FeatureResponse::new);
    }

    public FeatureResponse putFeature(final byte[] token, final String name, final String declaration) {
        return run(manager -> manager.putFeature(FeatureManager.request(token), name, declaration), FeatureResponse::new);
    }

    /**
     * Declares a feature with the credentials of the request: the way to replace a declaration when the
     * setting {@code eds.auth.acts.need.passphrase} asks for the passphrase.
     *
     * @param request The credentials, the name of the feature and its declaration
     * @return The feature
     */
    public FeatureResponse declareFeature(final DeclareFeatureRequest request) {
        return run(manager -> manager.declareFeature(request), FeatureResponse::new);
    }

    public FeatureResponse deleteFeature(final byte[] token, final String name) {
        return run(manager -> manager.deleteFeature(token, name), FeatureResponse::new);
    }

    // =========================================================================
    // The features of a Circle
    // =========================================================================

    public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
        return run(manager -> manager.circleFeatures(token, circleId), CircleFeatureResponse::new);
    }

    public CircleFeatureResponse setCircleFeature(final byte[] token, final String circleId, final String name, final FeatureState state) {
        return run(manager -> manager.setCircleFeature(token, circleId, name, state), CircleFeatureResponse::new);
    }

    public CircleFeatureResponse removeCircleFeature(final byte[] token, final String circleId, final String name) {
        return run(manager -> manager.removeCircleFeature(token, circleId, name), CircleFeatureResponse::new);
    }

    // =========================================================================
    // Entries
    // =========================================================================

    public EntryResponse addEntry(final byte[] token, final String circleId, final String feature, final EntryRequest body) {
        return run(manager -> manager.addEntry(token, circleId, feature, body), EntryResponse::new);
    }

    public EntryResponse changeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final EntryRequest body) {
        return run(manager -> manager.changeEntry(token, circleId, feature, entryId, body), EntryResponse::new);
    }

    public EntryResponse removeEntry(final byte[] token, final String circleId, final String feature, final String entryId) {
        return run(manager -> manager.removeEntry(token, circleId, feature, entryId), EntryResponse::new);
    }

    public EntryResponse closeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final Boolean closed) {
        return run(manager -> manager.closeEntry(token, circleId, feature, entryId, closed), EntryResponse::new);
    }

    public EntryResponse entry(final byte[] token, final String circleId, final String feature, final String entryId) {
        return entry(token, circleId, feature, entryId, ContentGate.OPEN);
    }

    /** As {@link #entry(byte[], String, String, String)}, for who counts the large content which is loaded. */
    public EntryResponse entry(final byte[] token, final String circleId, final String feature, final String entryId, final ContentGate gate) {
        return run(manager -> {
            manager.askBeforeLoading(gate);
            return manager.entry(token, circleId, feature, entryId);
        }, EntryResponse::new);
    }

    public EntryResponse entries(final byte[] token, final String circleId, final String feature, final EntryQuery query) {
        return entries(token, circleId, feature, query, ContentGate.OPEN);
    }

    /** As {@link #entries(byte[], String, String, EntryQuery)}, for who counts the large content which is loaded. */
    public EntryResponse entries(final byte[] token, final String circleId, final String feature, final EntryQuery query, final ContentGate gate) {
        return entries(token, circleId, feature, query, gate, _ -> { });
    }

    /**
     * As {@link #entries(byte[], String, String, EntryQuery, ContentGate)}, for who can refuse a page which was found: the check
     * throws an {@link EDSException} then, and what the listing deleted is undone with it, as with any other refusal.
     */
    public EntryResponse entries(final byte[] token, final String circleId, final String feature, final EntryQuery query, final ContentGate gate,
                                 final Consumer<EntryResponse> check) {
        return run(manager -> {
            manager.askBeforeLoading(gate);
            final EntryResponse page = manager.entries(token, circleId, feature, query);
            check.accept(page);
            return page;
        }, EntryResponse::new);
    }

    /**
     * The most bytes of a content which is given inline now.
     *
     * @return The limit in bytes
     */
    public long inlineLimit() {
        return settings.getDataMaxInlineSize();
    }

    public EntryResponse count(final byte[] token, final String circleId, final String feature, final String kind, final Long after) {
        return run(manager -> manager.count(token, circleId, feature, kind, after), EntryResponse::new);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /**
     * Runs one call of the manager. A failure becomes the response, and the
     * transaction is rolled back, so nothing of a refused request stays.
     */
    private <R extends EDSResponse> R run(final Function<FeatureManager, R> call, final BiFunction<ReturnCode, String, R> failure) {
        final FeatureManager manager = new FeatureManager(settings, entityManager);
        manager.limitAttempts(authLimit);
        manager.limitWrites(writes);
        try {
            final R response = call.apply(manager);
            if (changes != null) {
                for (final FeatureEvent event : toTell(manager.events())) {
                    changes.accept(event);
                }
            }
            return response;
        } catch (EDSException e) {
            Transactions.markRollbackOnly(transactions);
            LOGGER.debug("The request failed.", e);
            return failure.apply(e.getReturnCode(), e.getMessage());
        }
    }

    /**
     * What is told of the changes of one request. Past a number of removed entries the change of the feature is told in
     * their place, on which a client reads the entries again: a frame for each of thousands is more than may wait for a
     * connection, which would be closed. All entries of a request are of one feature of one Circle.
     */
    private static List<FeatureEvent> toTell(final List<FeatureEvent> events) {
        final List<FeatureEvent> others = events.stream().filter(event -> event.change() != FeatureEvent.Change.REMOVED).toList();
        List<FeatureEvent> told = events;
        if ((events.size() - others.size()) > MAX_REMOVED_TOLD) {
            told = new ArrayList<>(others);
            // The removals come first in an add which displaces entries, and so does what stands for them.
            told.addFirst(new FeatureEvent(FeatureEvent.Change.FEATURE, events.getFirst().circleId(), events.getFirst().feature(), null));
        }

        return told;
    }
}
