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

import net.haugr.eds.core.features.EntryQuery;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Collections;
import java.util.stream.Collectors;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongFunction;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.NameRule;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.dtos.CircleFeature;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.dtos.Feature;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.DeclareFeatureRequest;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.responses.CircleFeatureResponse;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.api.responses.FeatureResponse;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.AuthorizationException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.IllegalActionException;
import net.haugr.eds.core.exceptions.VerificationException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.features.FeatureDeclaration;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.stream.LargeContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Business logic of the features (FEATURES.md). A feature is a declaration: the
 * kinds of its entries, and for each kind rules from the fixed set which
 * the stone knows. This class stores the entries and enforces the rules. It
 * never looks into the content of an entry, which is the clients' alone, in
 * a room and in a chamber alike.</p>
 *
 * <p>An entry is a Data Object of the type {@code entry} in the folder of
 * its feature, a hidden folder of the Circle's root folder, so its content is
 * encrypted with the Circle Secret like any other content (DATA.md, "Stored
 * content"). Beside it, the stone notes the kind, the place in the order of the
 * feature, the entry it is about, whether it is closed, and the author. The author
 * is sealed with a subkey of the Circle Secret, and the stone finds a Member's own
 * entries by a keyed value of that secret, so a copy of the database doesn't show
 * who wrote what.</p>
 *
 * <p>Every call authenticates the Session token, like a request of the
 * resource API. What happened is collected in {@link #events()}, for those
 * who are told about it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class FeatureManager extends AbstractManager<FeatureDao, EDSResponse, Authentication> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FeatureManager.class);

    private static final String NOT_SWITCHED_ON = " isn't switched on in the Circle.";
    private static final String MEDIA_TYPE = "application/octet-stream";
    /** The default number of entries in a listing. */
    public static final int DEFAULT_PAGE = 50;
    /** The most entries told as removed with one query for what they are about and one for their authors. */
    private static final int CONVERT_BATCH = 500;

    /** The bound of the content of one entry, which is as large as its kind allows. */
    private static final long NO_LIMIT = Long.MAX_VALUE;
    /** How often entries are looked for whose content grows before each look. */
    private static final int MAX_LOOKS = 3;

    private final List<FeatureEvent> events = new ArrayList<>();
    /** The Trustee row the request reads with, for content on a retiring secret. */
    private TrusteeEntity reader = null;
    /** The key row of the Circle Secret which the request reads with. */
    private long currentKeyId = 0;
    /** The retiring Circle Secret of the reader, while it is rotated; unwrapped once. */
    private SecretEDSKey retiring = null;
    /** The Circle Secret of a rotation which began after the reader was read; looked for once. */
    private SecretEDSKey next = null;
    private boolean lookedForNext = false;

    public FeatureManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new FeatureDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public EDSResponse perform(final Authentication request) {
        verifyRequest(request, Permission.FETCH_CIRCLE);
        return new EDSResponse(member.getName() + " successfully authenticated.");
    }

    /**
     * What the last call changed, in the order it happened.
     *
     * @return The events
     */
    public List<FeatureEvent> events() {
        return Collections.unmodifiableList(events);
    }

    // =========================================================================
    // For the socket
    // =========================================================================

    /**
     * The Member of a Session, for a connection of the socket.
     *
     * @param memberId      ID of the Member
     * @param accountName   Account name of the Member
     * @param sessionExpire When the Session ends
     * @param accountId     Internal ID for counting an account once across HTTP and the socket
     */
    public record Identity(String memberId, String accountName, LocalDateTime sessionExpire, Long accountId) {
    }

    /**
     * Authenticates the Session token.
     *
     * @param token Session token
     * @return The Member
     */
    public Identity identify(final byte[] token) {
        perform(request(token));
        return new Identity(member.getExternalId(), member.getName(), member.getSessionExpire(), member.getId());
    }

    /**
     * The Circles which the Member of the Session may read, i.e. whose
     * changes a connection may be told about.
     *
     * @param token Session token
     * @return IDs of the Circles
     */
    public Set<String> readableCircles(final byte[] token) {
        verifyRequest(request(token), Permission.FETCH_CIRCLE);
        final List<TrusteeEntity> found = dao.findTrusteesByMember(member, TrustLevel.getLevels(TrustLevel.READ));
        final Set<String> circles = HashSet.newHashSet(found.size());
        for (final TrusteeEntity trustee : found) {
            circles.add(trustee.getCircle().getExternalId());
        }

        return circles;
    }

    /**
     * Checks that the Member may send a signal in a feature of a Circle: a
     * short text which is passed on to the others and not stored. Every
     * Trustee may, if the feature is switched on and declares signals.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @return The least milliseconds between two signals of a connection
     */
    public long signal(final byte[] token, final String circleId, final String feature) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = writable(trustee, feature);
        final FeatureDeclaration declaration = declaration(circleFeature);
        throwConditionalException(!declaration.hasSignals(),
                ReturnCode.ILLEGAL_ACTION, featureNamed(feature) + " has no signals.");

        return declaration.signals();
    }

    // =========================================================================
    // The features of the stone
    // =========================================================================

    /**
     * The features which the stone offers. Every Member may read them, so a
     * client knows what it can show.
     *
     * @param token Session token
     * @return The features
     */
    public FeatureResponse features(final byte[] token) {
        verifyRequest(request(token), Permission.FETCH_CIRCLE);

        final FeatureResponse response = new FeatureResponse();
        for (final FeatureEntity entity : dao.findFeatures()) {
            response.addFeature(convert(entity));
        }

        return response;
    }

    /**
     * Adds a feature to those the stone offers, or replaces its declaration.
     * A replaced declaration counts for what is written afterwards, in every
     * Circle which has the feature, so the setting
     * {@code eds.auth.acts.need.passphrase} can ask for the passphrase then.
     *
     * @param request     The credentials of the Stone Administrator
     * @param name        Name of the feature
     * @param declaration The declaration
     * @return The feature
     */
    public FeatureResponse putFeature(final Authentication request, final String name, final String declaration) {
        verifyRequest(request, Permission.FETCH_CIRCLE);
        onlyStoneAdministrator();
        enterWrite();

        final FeatureDeclaration parsed = FeatureDeclaration.parse(declaration, maxSize());
        throwConditionalException(!Objects.equals(parsed.name(), name),
                ReturnCode.VERIFICATION_WARNING, "The declaration is of the feature '" + parsed.name() + "', not of '" + name + "'.");
        throwConditionalException(FeatureDeclaration.isReserved(name), ReturnCode.VERIFICATION_WARNING,
                "The name '" + name + "' is reserved: no feature is called file, thumbnail or name, as the first word of a context says what content is.");
        final String reservedKind = FeatureDeclaration.reservedContext(name, parsed.kinds().keySet());
        throwConditionalException(reservedKind != null, ReturnCode.VERIFICATION_WARNING, "The kind '" + reservedKind + "' of the feature '" + name
                + "' is reserved: its context '" + name + '|' + reservedKind + "' is the one of the signal of a call.");

        FeatureEntity entity = dao.findFeature(name);
        final boolean added = entity == null;
        if (added) {
            entity = new FeatureEntity();
            entity.setName(name);
        } else if (settings.hasPassphraseForActs()) {
            requirePassphrase(request, "replace the declaration of a feature");
        }
        entity.setVersion(parsed.version());
        entity.setDeclaration(declaration);
        confirmAdministratorRole();
        dao.save(entity);

        final FeatureResponse response = new FeatureResponse(featureNamed(name) + " was successfully " + (added ? "added." : "replaced."));
        response.addFeature(convert(entity));

        return response;
    }

    /**
     * As {@link #putFeature}, with the credentials, the name and the
     * declaration of one request, whose credential is cleared once it was
     * checked, whatever the answer.
     *
     * @param request The request of the Stone Administrator
     * @return The feature
     */
    public FeatureResponse declareFeature(final DeclareFeatureRequest request) {
        // A request without a body has no name to go on with.
        verify(request);
        final FeatureResponse response;
        try {
            response = putFeature(request, request.getFeature(), request.getDeclaration());
        } finally {
            Arrays.fill(request.getCredential(), (byte) 0);
        }

        return response;
    }

    /**
     * Removes a feature from those the stone offers. A feature which a Circle
     * has, switched on or off, can't be removed.
     *
     * @param token Session token of the Stone Administrator
     * @param name  Name of the feature
     * @return The outcome
     */
    public FeatureResponse deleteFeature(final byte[] token, final String name) {
        verifyRequest(request(token), Permission.FETCH_CIRCLE);
        onlyStoneAdministrator();
        enterWrite();

        final FeatureEntity entity = offered(name);
        final long circles = dao.countCirclesUsing(entity);
        throwConditionalException(circles > 0,
                ReturnCode.ILLEGAL_ACTION, featureNamed(name) + " can't be removed, as " + circles + " Circle(s) have it.");
        confirmAdministratorRole();
        dao.delete(entity);
        // A Circle which took the feature since the count is answered as the count would have answered.
        dao.flushChecked(null, () -> new IllegalActionException(featureNamed(name) + " can't be removed, as a Circle has it."));

        return new FeatureResponse(featureNamed(name) + " was successfully removed.");
    }

    // =========================================================================
    // The features of a Circle
    // =========================================================================

    /**
     * The features of a Circle with their state, for every Trustee.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @return The features of the Circle
     */
    public CircleFeatureResponse circleFeatures(final byte[] token, final String circleId) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        final TrusteeEntity trustee = findTrustee(circleId);

        final CircleFeatureResponse response = new CircleFeatureResponse();
        for (final CircleFeatureEntity entity : dao.findCircleFeatures(trustee.getCircle())) {
            response.addFeature(convert(entity));
        }

        return response;
    }

    /**
     * Switches a feature on in a Circle, off, or to read-only. Switching it
     * on for the first time makes its folder. Switched off, the entries
     * are kept and hidden.
     *
     * @param token    Session token of an administrator of the Circle
     * @param circleId ID of the Circle
     * @param name     Name of the feature
     * @param state    The state to give it
     * @return The feature of the Circle
     */
    public CircleFeatureResponse setCircleFeature(final byte[] token, final String circleId, final String name, final FeatureState state) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = administrator(circleId);
        throwConditionalNullException(state,
                ReturnCode.VERIFICATION_WARNING, "The state is missing: ON, READONLY or OFF.");
        final FeatureEntity feature = offered(name);
        final CircleEntity circle = trustee.getCircle();

        // Two requests don't both make the folder.
        dao.lockCircle(circle);
        confirmTrustee(trustee, TrustLevel.ADMIN);
        CircleFeatureEntity entity = dao.findCircleFeature(circle, name);
        final boolean made = entity == null;
        if (made) {
            entity = new CircleFeatureEntity();
            entity.setCircle(circle);
            entity.setFeature(feature);
            entity.setFolderId(createFolder(circleId, name).getId());
            entity.setNextPosition(1L);
        }
        entity.setState(state);
        dao.save(entity);
        if (made) {
            // The hidden folder is an object which counts: the last check of the ceiling, as the last thing written.
            StorageCeiling.confirm(settings, dao);
        }
        events.add(new FeatureEvent(FeatureEvent.Change.FEATURE, circleId, name, null));

        final CircleFeatureResponse response = new CircleFeatureResponse(featureNamed(name) + " is " + describe(state) + " in the Circle '" + circle.getName() + "'.");
        response.addFeature(convert(entity));

        return response;
    }

    /**
     * Removes a feature from a Circle, with all its entries. This is the
     * explicit step which switching off isn't.
     *
     * @param token    Session token of an administrator of the Circle
     * @param circleId ID of the Circle
     * @param name     Name of the feature
     * @return The outcome
     */
    public CircleFeatureResponse removeCircleFeature(final byte[] token, final String circleId, final String name) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = administrator(circleId);
        final CircleEntity circle = trustee.getCircle();

        dao.lockCircle(circle);
        confirmTrustee(trustee, TrustLevel.ADMIN);
        final CircleFeatureEntity entity = dao.findCircleFeature(circle, name);
        throwConditionalNullException(entity,
                ReturnCode.IDENTIFICATION_WARNING, "The Circle doesn't have the feature '" + name + "'.");

        final long removed = dao.countEntries(entity, null, null, Map.of());
        dao.deleteEntriesOf(entity);
        // The feature goes first, then its folder, which the feature's foreign
        // key names (the database would delete the feature with its folder).
        final MetadataEntity folder = dao.find(MetadataEntity.class, entity.getFolderId());
        dao.delete(entity);
        dao.delete(folder);
        events.add(new FeatureEvent(FeatureEvent.Change.FEATURE, circleId, name, null));

        return new CircleFeatureResponse(featureNamed(name) + " was removed from the Circle '" + circle.getName() + "', with " + removed + " entries.");
    }

    // =========================================================================
    // Entries
    // =========================================================================

    /**
     * Adds an entry. For a kind which keeps one entry per Member, or one
     * per Member about each entry, a new entry replaces the Member's old
     * one, which keeps its ID and gets a new position.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param body     Kind, content, and optionally name and the entry it is about
     * @return The entry
     */
    public EntryResponse addEntry(final byte[] token, final String circleId, final String feature, final EntryRequest body) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = writable(trustee, feature);
        // A request without a body names no kind, and is refused as one which names none.
        final EntryRequest given = (body != null) ? body : new EntryRequest();
        final FeatureDeclaration.Kind asked = addable(trustee, circleFeature, given.getKind());
        final byte[] content = content(given.getContent(), asked, true);
        // The content of a chamber is sealed by its client: refused before the lock of the Circle.
        ChamberContent.refuseUnsealed(trustee.getCircle(), content);
        final String name = name(given.getName());

        // The position, and the one entry a Member may have, need the
        // entries of the Circle to stand still. The feature was read before
        // the lock, so its next position may be stale: another request may
        // have taken it meanwhile. It is read again under the lock.
        // Unwrapped before the lock, so the other writers of the Circle
        // don't wait for it; checked again under the lock.
        final Early early = unwrapEarly(trustee);
        dao.lockCircle(trustee.getCircle());
        stillWritable(trustee, circleFeature);
        // The declaration may have been replaced while this waited for the lock: what follows is decided by the one which counts now.
        final FeatureDeclaration.Kind kind = addable(trustee, circleFeature, asked.name());
        refuseTooLarge(content, kind);
        final EntryEntity about = about(circleFeature, kind, given.getAbout());
        final SecretEDSKey circleSecret = circleSecret(trustee, early);

        if ((kind.keep() == FeatureDeclaration.Keep.MEMBER) || (kind.keep() == FeatureDeclaration.Keep.MEMBER_ABOUT)) {
            final EntryEntity own = dao.findOwnEntry(circleFeature, kind.name(), ownerTags(circleSecret, circleId), (kind.keep() == FeatureDeclaration.Keep.MEMBER_ABOUT) ? about.getId() : null);
            if (own != null) {
                refuseClosed(own);
                refuseCycle(own, about);
                final EntryResponse replaced = replace(trustee, circleFeature, circleSecret, own, about, name, content);
                StorageCeiling.confirm(settings, dao);
                return replaced;
            }
        }

        // What the new entry displaces goes first, so neither its bytes nor its name are in the way; if the add is refused after it, the rollback undoes it.
        // Entries of an earlier declaration can be about each other the other way round, so what the new one is about can be among them.
        final List<Entry> displaced = makeRoom(circleFeature, kind, circleId, circleSecret);
        throwConditionalException(displaced.stream().anyMatch(gone -> gone.getEntryId().equals(given.getAbout())),
                ReturnCode.ILLEGAL_ACTION, "The entry is about an older one of its kind, through others, which the kind no longer keeps, and would be removed with it: "
                        + "remove the older one first, or add the entry about another.");

        final MetadataEntity metadata = new MetadataEntity();
        metadata.setCircle(trustee.getCircle());
        metadata.setParentId(circleFeature.getFolderId());
        metadata.setType(dao.findDataTypeByName(Constants.ENTRY_TYPENAME));
        metadata.setMediaType(MEDIA_TYPE);
        metadata.setName(freeName(circleFeature, name, null));
        dao.save(metadata);
        encryptAndSave(dao, trustee, circleSecret, metadata, content);

        final EntryEntity entry = new EntryEntity();
        entry.setMetadata(metadata);
        entry.setCircleFeature(circleFeature);
        entry.setKind(kind.name());
        entry.setPosition(nextPosition(circleFeature));
        entry.setAboutId((about != null) ? about.getId() : null);
        entry.setOwnerTag(EntrySeals.ownerTag(circleSecret, circleId, member.getExternalId()));
        entry.setAuthor(EntrySeals.sealAuthor(circleSecret, circleId, entry, member.getExternalId()));
        entry.setClosed(Boolean.FALSE);
        dao.save(entry);

        final Entry added = convert(entry, circleId, circleSecret);
        events.add(new FeatureEvent(FeatureEvent.Change.ADDED, circleId, feature, added));
        StorageCeiling.confirm(settings, dao);

        final EntryResponse response = new EntryResponse("The entry was successfully added.");
        response.addEntry(added);

        return response;
    }

    /**
     * Changes the content of an entry, its name, or both.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param entryId  ID of the entry
     * @param body     The new content, the new name, or both
     * @return The entry
     */
    public EntryResponse changeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final EntryRequest body) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = writable(trustee, feature);
        throwConditionalException((body == null) || ((body.getContent() == null) && (body.getName() == null)),
                ReturnCode.VERIFICATION_WARNING, "Neither a new content nor a new name was given.");

        // Unwrapped before the lock, so the other writers of the Circle
        // don't wait for it; checked again under the lock.
        final Early early = unwrapEarly(trustee);
        dao.lockCircle(trustee.getCircle());
        stillWritable(trustee, circleFeature);
        final EntryEntity entry = entry(circleFeature, entryId);
        final FeatureDeclaration.Kind kind = kind(circleFeature, entry.getKind());
        final SecretEDSKey circleSecret = circleSecret(trustee, early);
        allowed(kind.change(), kind, trustee, entry, circleSecret, circleId, "change");
        refuseClosed(entry);

        // The content comes before the first write, so a refused one leaves the name as it was; the kind is known only here.
        final byte[] content = (body.getContent() != null) ? content(body.getContent(), kind, true) : null;
        ChamberContent.refuseUnsealed(trustee.getCircle(), content);
        final MetadataEntity metadata = entry.getMetadata();
        final String name = name(body.getName());
        if (name != null) {
            metadata.setName(freeName(circleFeature, name, metadata));
            dao.save(metadata);
        }
        if (content != null) {
            dao.deleteContent(metadata);
            encryptAndSave(dao, trustee, circleSecret, metadata, content);
        }
        entry.setChanged(Utilities.newDate());
        dao.save(entry);
        StorageCeiling.confirm(settings, dao);

        final Entry changed = convert(entry, circleId, circleSecret);
        events.add(new FeatureEvent(FeatureEvent.Change.CHANGED, circleId, feature, changed));
        final EntryResponse response = new EntryResponse("The entry was successfully changed.");
        response.addEntry(changed);

        return response;
    }

    /**
     * Removes an entry, and with it the entries which are about it.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param entryId  ID of the entry
     * @return The entries which were removed, without their content
     */
    public EntryResponse removeEntry(final byte[] token, final String circleId, final String feature, final String entryId) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = writable(trustee, feature);

        // Unwrapped before the lock, so the other writers of the Circle
        // don't wait for it; checked again under the lock.
        final Early early = unwrapEarly(trustee);
        dao.lockCircle(trustee.getCircle());
        stillWritable(trustee, circleFeature);
        final EntryEntity entry = entry(circleFeature, entryId);
        final FeatureDeclaration.Kind kind = kind(circleFeature, entry.getKind());
        final SecretEDSKey circleSecret = circleSecret(trustee, early);
        allowedToRemove(kind, trustee, entry, circleSecret, circleId);
        refuseClosed(entry);
        final List<List<EntryEntity>> levels = levels(List.of(entry));
        refuseClosedBelow(levels);

        final EntryResponse response = new EntryResponse("The entry was successfully removed.");
        response.setEntries(removeLevels(levels, circleId, circleSecret));

        return response;
    }

    /**
     * Closes an entry, or opens it again. A closed entry can't be changed
     * or removed, nothing new can be about it, and what is about it can't
     * be changed or removed either.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param entryId  ID of the entry
     * @param closed   True to close, false to open again
     * @return The entry
     */
    public EntryResponse closeEntry(final byte[] token, final String circleId, final String feature, final String entryId, final Boolean closed) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        enterWrite();
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = writable(trustee, feature);
        throwConditionalNullException(closed,
                ReturnCode.VERIFICATION_WARNING, "Whether to close the entry or to open it again is missing.");
        final boolean close = closed;

        // Unwrapped before the lock, so the other writers of the Circle
        // don't wait for it; checked again under the lock.
        final Early early = unwrapEarly(trustee);
        dao.lockCircle(trustee.getCircle());
        stillWritable(trustee, circleFeature);
        final EntryEntity entry = entry(circleFeature, entryId);
        final FeatureDeclaration.Kind kind = kind(circleFeature, entry.getKind());
        final SecretEDSKey circleSecret = circleSecret(trustee, early);
        allowed(kind.close(), kind, trustee, entry, circleSecret, circleId, close ? "close" : "open");
        // An entry which is about a closed one stays as it is.
        refuseClosedAbove(entry);

        entry.setClosed(closed);
        dao.save(entry);

        final Entry changed = convert(entry, circleId, circleSecret);
        events.add(new FeatureEvent(FeatureEvent.Change.CHANGED, circleId, feature, changed));
        final EntryResponse response = new EntryResponse("The entry was successfully " + (close ? "closed." : "opened again."));
        response.addEntry(changed);

        return response;
    }

    /**
     * Reads one entry.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param entryId  ID of the entry
     * @return The entry
     */
    public EntryResponse entry(final byte[] token, final String circleId, final String feature, final String entryId) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = readable(trustee, feature);
        // The secret first, as for a page: a rotation which ends before the entry is opened takes the retiring one from the Trustee.
        final SecretEDSKey circleSecret = circleSecret(trustee);
        final Map<String, LocalDateTime> expiry = expiry(circleFeature);
        final FeatureDao.EntriesWithContent found = withContent(maximum -> dao.findEntryWithContent(circleFeature, entryId, expiry, maximum), NO_LIMIT);
        refuseUnknown(found.entries().isEmpty(), entryId);

        final EntryResponse response = new EntryResponse();
        response.addEntry(convert(found, circleId, circleSecret).getFirst());

        return response;
    }

    /**
     * A page of the entries of a feature in a Circle, the newest first unless
     * asked otherwise.
     *
     * @param token       Session token
     * @param circleId    ID of the Circle
     * @param feature        Name of the feature
     * @param query       Which entries, in which order, how many, and whether with content
     * @return The entries
     */
    public EntryResponse entries(final byte[] token, final String circleId, final String feature, final EntryQuery query) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = readable(trustee, feature);
        if (query.namePrefix() != null) {
            query.namePrefix(prefixOf(query.namePrefix()));
        }
        final int size = (query.limit() != null) ? query.limit() : DEFAULT_PAGE;
        throwConditionalException((size < 1) || (size > Constants.MAX_ENTRY_PAGE),
                ReturnCode.VERIFICATION_WARNING, "The limit must be from 1 to " + Constants.MAX_ENTRY_PAGE + '.');
        // What is past its age is not shown, whatever its feature's state; it is deleted only when the feature is on.
        final Map<String, LocalDateTime> expiry = expiry(circleFeature);
        final PageRules found = new PageRules(expiry, aboutId(circleFeature, query, expiry), circleSecret(trustee));
        final boolean expired = (circleFeature.getState() == FeatureState.ON) && dao.existsExpired(circleFeature, pruned(expiry, query.kind()));
        final PageRules rules = expired ? pruneExpired(trustee, circleFeature, circleId, query, found) : found;

        // The page is read without a flush before each query, and with one
        // query for the entries, what they are about and their content, and one
        // for their authors. A page is bounded by the number of its
        // entries and, with the content, by its stored bytes (withContent).
        final EntryResponse response = new EntryResponse();
        dao.reading(() -> query.content()
                        ? convert(withContent(maximum -> dao.findEntryPage(circleFeature, query, rules.aboutId(), size, rules.expiry(), maximum), Constants.MAX_ENTRY_PAGE_BYTES),
                                circleId, rules.secret())
                        : convert(dao.findEntries(circleFeature, query, rules.aboutId(), size, rules.expiry()), circleId, rules.secret()))
                .forEach(response::addEntry);

        return response;
    }

    /**
     * Counts the entries of a feature in a Circle, which is how a client finds
     * what a Member hasn't seen yet.
     *
     * @param token    Session token
     * @param circleId ID of the Circle
     * @param feature     Name of the feature
     * @param kind     Only this kind, or null
     * @param after    Only entries after this position, or null
     * @return The number of entries
     */
    public EntryResponse count(final byte[] token, final String circleId, final String feature, final String kind, final Long after) {
        verifyRequest(request(token), Permission.FETCH_DATA, circleId);
        final TrusteeEntity trustee = findTrustee(circleId);
        final CircleFeatureEntity circleFeature = readable(trustee, feature);

        final EntryResponse response = new EntryResponse();
        response.setCount(dao.countEntries(circleFeature, kind, after, expiry(circleFeature)));

        return response;
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /**
     * Reads entries with their content. The statement which reads them measures their content, and reads none of it above its
     * bound. The first look is for what is small, as most of it is. More is announced to who gives the answer before it is loaded
     * ({@link net.haugr.eds.core.stream.ContentGate}), and looked for again, up to what may be given, or, without a limit, up to what was measured.
     *
     * @param look  Reads the entries, with at most so many stored bytes of content
     * @param limit The most stored bytes which may be given
     * @return The entries with their content
     * @throws EDSException CONTENT_TOO_LARGE above the limit, SERVICE_BUSY if there is no place, or the content grew after each look
     */
    private FeatureDao.EntriesWithContent withContent(final LongFunction<FeatureDao.EntriesWithContent> look, final long limit) {
        long maximum = LargeContent.WITHOUT_A_PLACE;
        FeatureDao.EntriesWithContent found = look.apply(maximum);
        for (int looks = 1; (found.stored() > maximum) && (looks < MAX_LOOKS); looks++) {
            refusePageOver(limit, found.stored());
            contentGate().loading(member.getId(), found.stored());
            maximum = (limit == NO_LIMIT) ? found.stored() : limit;
            found = look.apply(maximum);
        }
        refusePageOver(limit, found.stored());
        throwConditionalException(found.stored() > maximum,
                ReturnCode.SERVICE_BUSY, "The entry was changed while it was read; try again.");

        return found;
    }

    private static void refusePageOver(final long limit, final long stored) {
        throwConditionalException(stored > limit,
                ReturnCode.CONTENT_TOO_LARGE, "The page is too large: its content is more than "
                        + (limit / (1024 * 1024)) + " MiB as it is stored; ask for fewer entries, or without the content.");
    }

    private void onlyStoneAdministrator() {
        if (!member.isStoneAdministrator()) {
            throw new AuthorizationException("Only the Stone Administrator decides which features the stone offers.");
        }
    }

    private TrusteeEntity administrator(final String circleId) {
        final TrusteeEntity trustee = findTrustee(circleId);
        if (!has(trustee, TrustLevel.ADMIN)) {
            throw new AuthorizationException("Only an administrator of the Circle decides about its features.");
        }

        return trustee;
    }

    private static boolean has(final TrusteeEntity trustee, final TrustLevel level) {
        return TrustLevel.getLevels(level).contains(trustee.getTrustLevel());
    }

    private FeatureEntity offered(final String name) {
        final FeatureEntity feature = FeatureDeclaration.isName(name) ? dao.findFeature(name) : null;
        throwConditionalNullException(feature,
                ReturnCode.IDENTIFICATION_WARNING, "The stone doesn't offer a feature '" + name + "'.");

        return feature;
    }

    /** The feature of the Circle, if it isn't switched off. */
    private CircleFeatureEntity readable(final TrusteeEntity trustee, final String feature) {
        final CircleFeatureEntity circleFeature = FeatureDeclaration.isName(feature) ? dao.findCircleFeature(trustee.getCircle(), feature) : null;
        // A feature which is switched off is as if it weren't there.
        throwConditionalException((circleFeature == null) || (circleFeature.getState() == FeatureState.OFF),
                ReturnCode.IDENTIFICATION_WARNING, featureNamed(feature) + NOT_SWITCHED_ON);

        return circleFeature;
    }

    /** The feature of the Circle, if it is switched on. */
    private CircleFeatureEntity writable(final TrusteeEntity trustee, final String feature) {
        final CircleFeatureEntity circleFeature = readable(trustee, feature);
        throwConditionalException(circleFeature.getState() != FeatureState.ON,
                ReturnCode.ILLEGAL_ACTION, featureNamed(feature) + " is read-only in the Circle.");

        return circleFeature;
    }

    /**
     * Under the lock of the Circle, what was checked before it, again: the
     * Member is still a Trustee of the Circle (the caller checks the level), and the
     * feature is still switched on, as committed by those who held the lock
     * before. The feature is read anew.
     */
    private void stillWritable(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature) {
        readAnew(trustee, circleFeature);
        writable(trustee, circleFeature.getFeature().getName());
    }

    /**
     * Reads anew, under the lock of the Circle, what was read before it: the
     * Trustee, the feature of the Circle and its declaration, which a refresh
     * of the feature of the Circle does not take along. The declaration is not
     * held, so it can be replaced while this request goes on by the one it read.
     */
    private void readAnew(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature) {
        confirmTrustee(trustee, TrustLevel.READ);
        final String feature = circleFeature.getFeature().getName();
        // A feature which was removed and put again is another row, however it is named: not the one this request read.
        final CircleFeatureEntity found = dao.findCircleFeature(trustee.getCircle(), feature);
        throwConditionalException((found == null) || !found.getId().equals(circleFeature.getId()),
                ReturnCode.IDENTIFICATION_WARNING, featureNamed(feature) + NOT_SWITCHED_ON);
        dao.refresh(circleFeature);
        dao.refresh(circleFeature.getFeature());
    }

    private static FeatureDeclaration declaration(final CircleFeatureEntity circleFeature) {
        return FeatureDeclaration.parse(circleFeature.getFeature().getDeclaration(), Integer.MAX_VALUE);
    }

    private static FeatureDeclaration.Kind kind(final CircleFeatureEntity circleFeature, final String name) {
        final String feature = featureNamed(circleFeature.getFeature().getName());
        throwConditionalNullException(name,
                ReturnCode.VERIFICATION_WARNING, "An entry of the feature '" + circleFeature.getFeature().getName() + "' needs a kind, and none is given.");
        // What isn't a name can be of any length, and is not repeated.
        throwConditionalException(!FeatureDeclaration.isName(name),
                ReturnCode.VERIFICATION_WARNING, feature + " declares no such kind, as what is given is not the name of one.");
        final FeatureDeclaration.Kind kind = declaration(circleFeature).kind(name);
        throwConditionalNullException(kind,
                ReturnCode.VERIFICATION_WARNING, feature + " declares no kind '" + name + "'.");

        return kind;
    }

    /** The kind, if the Member may add an entry of it. */
    private static FeatureDeclaration.Kind addable(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature, final String name) {
        final FeatureDeclaration.Kind kind = kind(circleFeature, name);
        throwConditionalException(!has(trustee, kind.add()),
                ReturnCode.AUTHORIZATION_WARNING, "Adding an entry of the kind '" + kind.name() + "' needs the trust level " + kind.add() + " in the Circle.");

        return kind;
    }

    private int maxSize() {
        return (int) Math.min(Integer.MAX_VALUE, settings.getDataMaxInlineSize());
    }

    private EntryEntity entry(final CircleFeatureEntity circleFeature, final String entryId) {
        return entry(circleFeature, entryId, Map.of());
    }

    /** The entry, but for the reads not one which is past its age: the writers see it until it is pruned. */
    private EntryEntity entry(final CircleFeatureEntity circleFeature, final String entryId, final Map<String, LocalDateTime> cutoffs) {
        final EntryEntity entry = (entryId != null) ? dao.findEntry(circleFeature, entryId, cutoffs) : null;
        refuseUnknown(entry == null, entryId);

        return entry;
    }

    private static void refuseUnknown(final boolean unknown, final String entryId) {
        throwConditionalException(unknown,
                ReturnCode.IDENTIFICATION_WARNING, "The entry '" + entryId + "' is not an entry of the feature in the Circle.");
    }

    /** The entry which a new one is about, as the kind asks for it. */
    private EntryEntity about(final CircleFeatureEntity circleFeature, final FeatureDeclaration.Kind kind, final String aboutId) {
        if (kind.about() == null) {
            throwConditionalException(aboutId != null,
                    ReturnCode.VERIFICATION_WARNING, entryOfKind(kind) + " isn't about another entry.");
            return null;
        }
        throwConditionalNullException(aboutId,
                ReturnCode.VERIFICATION_WARNING, entryOfKind(kind) + " is about an entry of the kind '" + kind.about() + "', which is missing.");
        throwConditionalException(!Constants.ID_PATTERN.matcher(aboutId).matches(),
                ReturnCode.IDENTIFICATION_WARNING, "What a new entry is about must be given as the ID of an entry.");
        final EntryEntity about = entry(circleFeature, aboutId);
        throwConditionalException(!Objects.equals(kind.about(), about.getKind()),
                ReturnCode.VERIFICATION_WARNING, entryOfKind(kind) + " is about an entry of the kind '" + kind.about() + "', not '" + about.getKind() + "'.");
        refuseClosed(about);

        return about;
    }

    /**
     * Refuses if anything about the entry, directly or through others, is closed: the
     * removal takes along what is about the entry, and a closed entry can't be removed.
     * Open it first. Only for the removal of an entry; what a kind no longer
     * keeps is pruned whatever its state.
     *
     * @param levels What is then removed, the entry itself first
     */
    private static void refuseClosedBelow(final List<List<EntryEntity>> levels) {
        throwConditionalException(levels.stream().skip(1).flatMap(List::stream).anyMatch(below -> Boolean.TRUE.equals(below.getClosed())),
                ReturnCode.ILLEGAL_ACTION, "An entry about this one is closed; open it first.");
    }

    /** Refuses if the entry is closed, or what it is about, and so on upwards. */
    private void refuseClosed(final EntryEntity entry) {
        throwConditionalException(Boolean.TRUE.equals(entry.getClosed()),
                ReturnCode.ILLEGAL_ACTION, "The entry is closed.");
        refuseClosedAbove(entry);
    }

    /**
     * Refuses if what the entry is about is closed, and so on upwards to the end, however far it is: a chain
     * stored under several declarations can be longer than one of them allows. The entry is not above itself: in a
     * cycle, which an older stone let entries come into, the way up ends where it comes to an entry again.
     */
    private void refuseClosedAbove(final EntryEntity entry) {
        final Set<Long> met = new HashSet<>();
        met.add(entry.getId());
        EntryEntity current = dao.findEntryById(entry.getAboutId());
        while ((current != null) && met.add(current.getId())) {
            throwConditionalException(Boolean.TRUE.equals(current.getClosed()),
                    ReturnCode.ILLEGAL_ACTION, "The entry is about a closed one.");
            current = dao.findEntryById(current.getAboutId());
        }
    }

    /**
     * Refuses to move a stored entry under one which is about it, directly or through others. No declaration has a
     * cycle, but the kinds of entries stored under one may be about each other the other way round in the next. The
     * way up has no bound of levels, as a chain stored under several declarations can be longer than one of them
     * allows; it ends where it comes to an entry again, in a cycle which an older stone let entries come into.
     */
    private void refuseCycle(final EntryEntity entry, final EntryEntity about) {
        if ((about != null) && !about.getId().equals(entry.getAboutId())) {
            final Set<Long> met = new HashSet<>();
            EntryEntity current = about;
            while ((current != null) && met.add(current.getId())) {
                throwConditionalException(current.getId().equals(entry.getId()),
                        ReturnCode.ILLEGAL_ACTION, "The entry would be about itself, through what it is about.");
                current = dao.findEntryById(current.getAboutId());
            }
        }
    }

    /**
     * Refuses unless the requesting Member is one of those the rule names.
     * The author of an entry is one only while it may still add entries of
     * its kind: a Member who was given a lower trust level (READ) writes no
     * more, through the entries it wrote either, as an upload is refused then.
     * The Trustee row is the one read anew under the lock of the Circle.
     */
    private void allowed(final Set<FeatureDeclaration.Who> who, final FeatureDeclaration.Kind kind, final TrusteeEntity trustee, final EntryEntity entry,
                         final SecretEDSKey circleSecret, final String circleId, final String what) {
        final boolean author = who.contains(FeatureDeclaration.Who.AUTHOR) && has(trustee, kind.add())
                && ownerTags(circleSecret, circleId).contains(entry.getOwnerTag());
        final boolean adder = who.contains(FeatureDeclaration.Who.ADDERS) && has(trustee, kind.add());
        final boolean administrator = who.contains(FeatureDeclaration.Who.ADMINISTRATORS) && has(trustee, TrustLevel.ADMIN);

        if (!author && !adder && !administrator) {
            if (who.isEmpty()) {
                throw new IllegalActionException("Nobody may " + what + " an entry of the kind '" + kind.name() + "'.");
            }
            throw new AuthorizationException("The requesting Account may not " + what + " this entry.");
        }
    }

    /**
     * The rule of the kind for a removal, and beyond it: an Administrator of the
     * Circle may remove an entry whose author is no longer a Trustee of the Circle
     * (removed from it, or the account deleted), as nobody else could, and the
     * entry, a position for one, would stay for good. A kind which declares
     * {@code leave: remove} (a position, a track) loses such an entry anyway, in the next rotation of
     * the Circle Secret (RotationManager.removeLeft); this covers the time until then, and
     * the kinds which keep the entries of a Member who left. A kind which
     * nobody may remove stays so. The Trustees are read under the lock of the
     * Circle, so the author who is removed at this moment is seen as removed or not.
     */
    private void allowedToRemove(final FeatureDeclaration.Kind kind, final TrusteeEntity trustee, final EntryEntity entry,
                                 final SecretEDSKey circleSecret, final String circleId) {
        try {
            allowed(kind.remove(), kind, trustee, entry, circleSecret, circleId, "remove");
        } catch (AuthorizationException e) {
            if (!has(trustee, TrustLevel.ADMIN) || !authorHasLeft(entry, circleSecret, circleId)) {
                throw e;
            }
        }
    }

    /**
     * True if the author of the entry is no Trustee of the Circle. It is decided on the opened author, never on the
     * owner tag, as the rotation does (RotationManager.removeLeft): an author which can't be opened has not left.
     */
    private boolean authorHasLeft(final EntryEntity entry, final SecretEDSKey circleSecret, final String circleId) {
        final String author = EntrySeals.openAuthor(circleSecret, this::otherSecret, circleId, entry);

        return (author != null) && dao.findTrusteesByCircle(circleId).stream().noneMatch(trustee -> author.equals(trustee.getMember().getExternalId()));
    }

    private static byte[] content(final String encoded, final FeatureDeclaration.Kind kind, final boolean required) {
        throwConditionalException(required && (encoded == null),
                ReturnCode.VERIFICATION_WARNING, "The content is missing.");
        final byte[] content;
        try {
            content = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            final VerificationException exception = new VerificationException("The content must be Base64-encoded.");
            exception.initCause(e);
            throw exception;
        }
        refuseTooLarge(content, kind);

        return content;
    }

    private static void refuseTooLarge(final byte[] content, final FeatureDeclaration.Kind kind) {
        throwConditionalException(content.length > kind.size(),
                ReturnCode.CONTENT_TOO_LARGE, "The content of an entry of the kind '" + kind.name() + "' may have at most " + kind.size() + " bytes.");
    }

    private static String name(final String name) {
        if (name == null) {
            return null;
        }
        final String trimmed = labelOf(name);
        throwConditionalException(trimmed.isEmpty() || (trimmed.length() > Constants.MAX_NAME_LENGTH),
                ReturnCode.VERIFICATION_WARNING, "The name of an entry has 1 to " + Constants.MAX_NAME_LENGTH + " characters.");
        // The rule of every name the stone shows.
        final String flaw = NameRule.flaw(trimmed, NameRule.Kind.LABEL);
        throwConditionalException(flaw != null, ReturnCode.VERIFICATION_WARNING, "The name of an entry " + flaw + '.');

        return trimmed;
    }

    /** The name for an entry: the given one if it is free, or one of the stone's making. */
    private String freeName(final CircleFeatureEntity circleFeature, final String name, final MetadataEntity self) {
        if (name == null) {
            final byte[] random = new byte[8];
            RANDOM.nextBytes(random);
            return Utilities.newDate().toString() + '-' + HexFormat.of().formatHex(random);
        }
        throwConditionalException(dao.checkIfNameIsUsed((self != null) ? self.getId() : -1L, name, circleFeature.getFolderId()),
                ReturnCode.IDENTIFICATION_WARNING, "The feature has an entry with the name '" + name + "' in the Circle already.");

        return name;
    }

    private long nextPosition(final CircleFeatureEntity circleFeature) {
        final long position = circleFeature.getNextPosition();
        circleFeature.setNextPosition(position + 1);
        dao.save(circleFeature);

        return position;
    }

    /** A Member's new entry takes the place of their old one of the kind. */
    private EntryResponse replace(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature, final SecretEDSKey circleSecret,
                                  final EntryEntity own, final EntryEntity about, final String name, final byte[] content) {
        final String circleId = trustee.getCircle().getExternalId();
        final MetadataEntity metadata = own.getMetadata();
        if (name != null) {
            metadata.setName(freeName(circleFeature, name, metadata));
            dao.save(metadata);
        }
        dao.deleteContent(metadata);
        encryptAndSave(dao, trustee, circleSecret, metadata, content);
        // The new position is taken before the old one is given up, as two
        // entries can't share one.
        own.setPosition(nextPosition(circleFeature));
        own.setAboutId((about != null) ? about.getId() : null);
        own.setChanged(Utilities.newDate());
        dao.save(own);

        final Entry replaced = convert(own, circleId, circleSecret);
        events.add(new FeatureEvent(FeatureEvent.Change.CHANGED, circleId, circleFeature.getFeature().getName(), replaced));
        final EntryResponse response = new EntryResponse("The entry was successfully replaced.");
        response.addEntry(replaced);

        return response;
    }

    /** Removes what a kind doesn't keep beside a new entry: entries past their age, or beyond their number less one. Returns them, with what was about them. */
    private List<Entry> makeRoom(final CircleFeatureEntity circleFeature, final FeatureDeclaration.Kind kind, final String circleId, final SecretEDSKey circleSecret) {
        final List<EntryEntity> gone;
        if (kind.keep() == FeatureDeclaration.Keep.AGE) {
            gone = dao.findEntriesOlderThan(circleFeature, kind.name(), Utilities.newDate().minusSeconds(kind.keepValue()));
        } else if (kind.keep() == FeatureDeclaration.Keep.COUNT) {
            gone = dao.findEntriesBeyond(circleFeature, kind.name(), (int) Math.min(Integer.MAX_VALUE, kind.keepValue() - 1));
        } else {
            gone = List.of();
        }
        return removeAll(gone, circleId, circleSecret);
    }

    /**
     * Removes the entries with all that is about them, directly or through others, in a few statements for each
     * level. Each entry is told as removed once, and before the entry it is about, but for an old cycle.
     *
     * @return The entries which were removed, without their content
     */
    private List<Entry> removeAll(final List<EntryEntity> roots, final String circleId, final SecretEDSKey circleSecret) {
        return removeLevels(levels(roots), circleId, circleSecret);
    }

    /**
     * The entries, then what is about them, level by level to the end, so nothing is left which is about an entry
     * that is gone. A chain stored under several declarations can have more levels than one of them allows. Each
     * entry is there once, which ends a cycle too.
     */
    private List<List<EntryEntity>> levels(final List<EntryEntity> roots) {
        final Map<Long, EntryEntity> met = new LinkedHashMap<>();
        List<EntryEntity> found = roots;
        while (!found.isEmpty()) {
            found.forEach(entry -> met.put(entry.getId(), entry));
            found = deeper(found, met.keySet());
        }

        return byDepth(met);
    }

    /**
     * The entries by levels, each at a deeper one than the entry it is about: of several roots, as a prune has them, one can
     * be about an entry below another. The entries of an old cycle, and what is about them, have no first level: they come
     * last, one by one, in the order they were met.
     */
    private static List<List<EntryEntity>> byDepth(final Map<Long, EntryEntity> met) {
        final Map<Long, List<EntryEntity>> about = met.values().stream()
                .filter(entry -> met.containsKey(entry.getAboutId())).collect(Collectors.groupingBy(EntryEntity::getAboutId));
        final Map<Long, EntryEntity> left = new LinkedHashMap<>(met);
        final List<List<EntryEntity>> levels = new ArrayList<>();
        List<EntryEntity> level = met.values().stream().filter(entry -> !met.containsKey(entry.getAboutId())).toList();
        while (!level.isEmpty()) {
            levels.add(level);
            level.forEach(entry -> left.remove(entry.getId()));
            level = level.stream().flatMap(entry -> about.getOrDefault(entry.getId(), List.of()).stream()).toList();
        }
        left.values().forEach(entry -> levels.add(List.of(entry)));

        return levels;
    }

    private List<Entry> removeLevels(final List<List<EntryEntity>> levels, final String circleId, final SecretEDSKey circleSecret) {
        final List<EntryEntity> gone = new ArrayList<>();
        for (int depth = levels.size() - 1; depth >= 0; depth--) {
            gone.addAll(levels.get(depth));
        }
        final List<Entry> removed = new ArrayList<>(gone.size());
        for (int from = 0; from < gone.size(); from += CONVERT_BATCH) {
            final List<EntryEntity> batch = gone.subList(from, Math.min(gone.size(), from + CONVERT_BATCH));
            for (final Entry entry : convert(batch, abouts(batch), circleId, circleSecret, Map.of())) {
                removed.add(entry);
                events.add(new FeatureEvent(FeatureEvent.Change.REMOVED, circleId, entry.getFeature(), entry));
            }
        }
        dao.deleteEntries(gone);

        return removed;
    }

    /** The entries which are about the given ones and not among those already met: an entry about another of the set is told once. */
    private List<EntryEntity> deeper(final List<EntryEntity> level, final Set<Long> known) {
        return dao.findEntriesAboutAny(level.stream().map(EntryEntity::getId).toList()).stream().filter(entry -> !known.contains(entry.getId())).toList();
    }

    /** The cutoffs of the kinds a listing prunes: all of them, or the one the listing is of. */
    private static Map<String, LocalDateTime> pruned(final Map<String, LocalDateTime> expiry, final String kind) {
        if (kind == null) {
            return expiry;
        }
        final LocalDateTime cutoff = expiry.get(kind);

        return (cutoff != null) ? Map.of(kind, cutoff) : Map.of();
    }

    /**
     * What the feature keeps up to an age: for each kind which does, the time before which its entries are
     * expired, taken once for the request.
     */
    static Map<String, LocalDateTime> expiry(final CircleFeatureEntity circleFeature) {
        final Map<String, LocalDateTime> cutoffs = new TreeMap<>();
        final LocalDateTime now = Utilities.newDate();
        for (final FeatureDeclaration.Kind kind : declaration(circleFeature).kinds().values()) {
            if (kind.keep() == FeatureDeclaration.Keep.AGE) {
                cutoffs.put(kind.name(), now.minusSeconds(kind.keepValue()));
            }
        }

        return cutoffs;
    }

    /**
     * What a page is read by, all of it from the same reading of the feature.
     *
     * @param expiry  For each kind kept up to an age, the time before which its entries are expired
     * @param aboutId The entry which those of the page are about, or null
     * @param secret  The Circle Secret
     */
    private record PageRules(Map<String, LocalDateTime> expiry, Long aboutId, SecretEDSKey secret) {
    }

    /** The entry which those of the page are to be about; one past its age is not found. */
    private Long aboutId(final CircleFeatureEntity circleFeature, final EntryQuery query, final Map<String, LocalDateTime> expiry) {
        return (query.about() != null) ? entry(circleFeature, query.about(), expiry).getId() : null;
    }

    /**
     * A listing which found entries past their age deletes them, under the lock of the Circle which every other
     * write of the Circle takes, so a reply which is added meanwhile keeps what it is about. The seven other
     * listings which came at the same time wait for the lock and find nothing. What was read before the lock is
     * read anew: the Trustee, the feature (read-only by now, nothing is deleted; switched off, it is as if it
     * weren't there), its declaration with the ages, the entry the page is about and the Circle Secret. The page is
     * read by the same ages, at the same time, as was deleted by. A write which is not counted (the Member has no
     * slot) deletes nothing: the page does not show what is past its age either way.
     *
     * @return What to read the page by
     */
    private PageRules pruneExpired(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature, final String circleId,
                                   final EntryQuery query, final PageRules found) {
        try {
            enterWrite();
        } catch (EDSException e) {
            if (e.getReturnCode() != ReturnCode.SERVICE_BUSY) {
                throw e;
            }
            return found;
        }
        final Early early = new Early(trustee.getKey().getId(), found.secret());
        dao.lockCircle(trustee.getCircle());
        readAnew(trustee, circleFeature);
        readable(trustee, circleFeature.getFeature().getName());
        final Map<String, LocalDateTime> expiry = expiry(circleFeature);
        final PageRules current = new PageRules(expiry, aboutId(circleFeature, query, expiry), circleSecret(trustee, early));
        if (circleFeature.getState() == FeatureState.ON) {
            pruned(expiry, query.kind()).forEach((kind, before) ->
                    removeAll(dao.findEntriesOlderThan(circleFeature, kind, before), circleId, current.secret()));
        }

        return current;
    }

    private MetadataEntity createFolder(final String circleId, final String feature) {
        final MetadataEntity root = dao.findRootByMemberCircle(member.getId(), circleId);
        throwConditionalNullException(root,
                ReturnCode.INTEGRITY_ERROR, "No root folder could be found for the Circle '" + circleId + "', please contact the administrators.");
        final String name = FeatureDeclaration.folder(feature);
        // A folder of that name from before the stone offered the feature isn't
        // taken over: what is in it isn't the feature's. The name is compared
        // ignoring case, as the database holds names unique.
        final String taken = "The Circle has something named '" + name + "' already, which the feature would need as its folder.";
        throwConditionalException(dao.checkIfNameIsUsed(-1L, name, root.getId()),
                ReturnCode.ILLEGAL_ACTION, taken);

        final MetadataEntity folder = new MetadataEntity();
        folder.setCircle(root.getCircle());
        folder.setParentId(root.getId());
        folder.setType(dao.findDataTypeByName(Constants.FOLDER_TYPENAME));
        folder.setName(name);
        dao.saveChecked(folder, () -> new IllegalActionException(taken), null);

        return folder;
    }

    // -------------------------------------------------------------------------
    // Conversions
    // -------------------------------------------------------------------------

    private static Feature convert(final FeatureEntity entity) {
        final Feature feature = new Feature();
        feature.setName(entity.getName());
        feature.setVersion(entity.getVersion());
        feature.setDeclaration(entity.getDeclaration());

        return feature;
    }

    private static CircleFeature convert(final CircleFeatureEntity entity) {
        final CircleFeature feature = new CircleFeature();
        feature.setName(entity.getFeature().getName());
        feature.setVersion(entity.getFeature().getVersion());
        feature.setState(entity.getState());

        return feature;
    }

    /**
     * The Circle Secret, from the Trustee row as it is now: a rotation of the
     * secret (RUNTIME.md, "Rotating a Circle Secret") may have started since
     * the row was read, and authors and owner tags are sealed with the current
     * secret. For a write, the Circle is locked before, so it is the secret the
     * entry is stored with.
     *
     * @param trustee The requesting Member's Trustee row
     * @return The current Circle Secret
     */
    private SecretEDSKey circleSecret(final TrusteeEntity trustee) {
        readBy(trustee);
        return unwrapCircleKey(trustee);
    }

    private void readBy(final TrusteeEntity trustee) {
        refreshTrustee(trustee);
        reader = trustee;
        currentKeyId = trustee.getKey().getId();
        retiring = null;
        next = null;
        lookedForNext = false;
    }

    /** The Circle Secret unwrapped before the Circle is locked, and the key row it is of. */
    private record Early(long keyId, SecretEDSKey secret) {
    }

    /**
     * Unwraps the Circle Secret before the Circle is locked: the
     * unwrap (ECDH and ML-KEM) takes the longest of a write, and every other
     * writer of the Circle would wait for it under the lock.
     *
     * @param trustee The requesting Member's Trustee row, as read before the lock
     * @return The secret, with the key row it is of
     */
    private Early unwrapEarly(final TrusteeEntity trustee) {
        return new Early(trustee.getKey().getId(), unwrapCircleKey(trustee));
    }

    /**
     * The current Circle Secret under the lock. The Trustee row is read
     * again, as a rotation may have installed a new key before the lock was
     * had; the secret unwrapped before the lock is used while it is still
     * the current one, else the new one is unwrapped.
     *
     * @param trustee The requesting Member's Trustee row
     * @param early   The secret unwrapped before the lock
     * @return The current Circle Secret
     */
    private SecretEDSKey circleSecret(final TrusteeEntity trustee, final Early early) {
        readBy(trustee);
        return (trustee.getKey().getId() == early.keyId()) ? early.secret() : unwrapCircleKey(trustee);
    }

    /** The retiring Circle Secret while it is rotated, else null. */
    private SecretEDSKey retiringSecret() {
        if ((retiring == null) && (reader != null) && (reader.getPreviousKey() != null)) {
            retiring = unwrapCircleKey(reader, reader.getPreviousKey().getId());
        }
        return retiring;
    }

    /**
     * The secret of an entry which isn't sealed with the one the request reads with: the retiring one, or, if there is none, that of a
     * rotation which began since, and has moved the entry already. The Trustee row is read again for that, once in a request.
     */
    private SecretEDSKey otherSecret() {
        final SecretEDSKey previous = (next == null) ? retiringSecret() : null;
        if ((previous == null) && (reader != null) && !lookedForNext) {
            lookedForNext = true;
            refreshTrustee(reader);
            next = (reader.getKey().getId() == currentKeyId) ? null : unwrapCircleKey(reader);
        }
        return (previous == null) ? next : previous;
    }

    /** The secret an entry's content is stored with, or null if the Trustee has it no longer, or not yet. */
    private SecretEDSKey contentSecret(final SecretEDSKey circleSecret, final DataEntity data) {
        return ((reader == null) || (data.getKey().getId() == currentKeyId)) ? circleSecret : otherSecret();
    }

    /**
     * The owner tags of the requesting Member: while the Circle Secret is
     * rotated, an entry may still have the one of the retiring secret, as the
     * entries are sealed anew one by one.
     */
    private List<String> ownerTags(final SecretEDSKey circleSecret, final String circleId) {
        final String current = EntrySeals.ownerTag(circleSecret, circleId, member.getExternalId());
        final SecretEDSKey previous = retiringSecret();
        return (previous != null) ? List.of(current, EntrySeals.ownerTag(previous, circleId, member.getExternalId())) : List.of(current);
    }

    /** An entry as the write of it is answered, with its content: under the lock of the Circle, so nothing is written meanwhile. */
    private Entry convert(final EntryEntity entity, final String circleId, final SecretEDSKey circleSecret) {
        return convert(List.of(entity), abouts(List.of(entity)), circleId, circleSecret, dao.findDataByMetadata(List.of(entity.getMetadata()))).getFirst();
    }

    /** Entries which were read with their content; they leave the persistence context afterwards. */
    private List<Entry> convert(final FeatureDao.EntriesWithContent found, final String circleId, final SecretEDSKey circleSecret) {
        final List<Entry> entries = convert(found.entries(), found.abouts(), circleId, circleSecret, found.content());
        dao.letGo(found);

        return entries;
    }

    private List<Entry> convert(final FeatureDao.EntriesWithoutContent found, final String circleId, final SecretEDSKey circleSecret) {
        return convert(found.entries(), found.abouts(), circleId, circleSecret, Map.of());
    }

    /** What the entries of a write are about, read by itself: under the lock of the Circle, so nothing is removed meanwhile. */
    private Map<Long, String> abouts(final List<EntryEntity> entities) {
        return dao.findEntryExternalIds(entities.stream().map(EntryEntity::getAboutId).filter(Objects::nonNull).collect(Collectors.toSet()));
    }

    /**
     * The entries as the API gives them. Their authors' names are read with
     * one query for all of them, not one for each entry.
     *
     * @param entities      The entries
     * @param abouts        The external ID of what each is about, by the internal ID of that
     * @param circleId      ID of the Circle
     * @param circleSecret  The current Circle Secret
     * @param contents      The content to give, by the internal ID of the Metadata of its entry; empty for none
     * @return The entries, in the same order
     */
    private List<Entry> convert(final List<EntryEntity> entities, final Map<Long, String> abouts, final String circleId, final SecretEDSKey circleSecret,
                                final Map<Long, DataEntity> contents) {
        final List<String> authors = new ArrayList<>(entities.size());
        for (final EntryEntity entity : entities) {
            authors.add(EntrySeals.openAuthor(circleSecret, this::otherSecret, circleId, entity));
        }
        final Map<String, String> names = dao.findMemberNames(authors.stream().filter(Objects::nonNull).collect(Collectors.toSet()));

        final List<Entry> entries = new ArrayList<>(entities.size());
        for (int i = 0; i < entities.size(); i++) {
            final EntryEntity entity = entities.get(i);
            final MetadataEntity metadata = entity.getMetadata();
            final Entry entry = new Entry();
            entry.setEntryId(metadata.getExternalId());
            entry.setCircleId(circleId);
            entry.setFeature(entity.getCircleFeature().getFeature().getName());
            entry.setKind(entity.getKind());
            entry.setPosition(entity.getPosition());
            entry.setAbout((entity.getAboutId() != null) ? abouts.get(entity.getAboutId()) : null);
            entry.setName(metadata.getName());
            // Of the entry, by which its age is counted: its metadata was made before the content was stored.
            entry.setAdded(entity.getAdded());
            entry.setChanged(entity.getChanged());
            entry.setClosed(Boolean.TRUE.equals(entity.getClosed()));
            final String memberId = authors.get(i);
            entry.setMemberId(memberId);
            entry.setAccountName((memberId != null) ? names.get(memberId) : null);
            final DataEntity data = contents.get(metadata.getId());
            if (data != null) {
                entry.setContent(content(circleSecret, data, metadata));
            }
            entries.add(entry);
        }

        return entries;
    }

    /** The decrypted content, Base64; null if it can't be read. */
    private String content(final SecretEDSKey circleSecret, final DataEntity data, final MetadataEntity metadata) {
        // Not in the try: a Member who is found removed from the Circle as the Trustee is read again is refused, which is no damage.
        final SecretEDSKey secret = contentSecret(circleSecret, data);
        String encoded = null;
        if (secret == null) {
            LOGGER.warn("The entry {} can't be read: the Circle Secret of the entry is not available.", metadata.getExternalId());
        } else {
            try {
                final byte[] content = DataFormat.decrypt(secret, dataContext(data), data.getData());
                encoded = Base64.getEncoder().encodeToString(content);
                Arrays.fill(content, (byte) 0);
            } catch (RuntimeException e) {
                // A damaged entry mustn't hide the others. The sanity check reports it only if the checksum of the
                // stored bytes is wrong too: it has no key, so this line is all that tells of one which only fails to decrypt.
                LOGGER.warn("The entry {} can't be read: {}", metadata.getExternalId(), e.getMessage());
            }
        }

        return encoded;
    }

    private static String describe(final FeatureState state) {
        return switch (state) {
            case ON -> "switched on";
            case READONLY -> "read-only";
            case OFF -> "switched off";
        };
    }

    /**
     * The request of a Session.
     *
     * @param token Session token
     * @return The request
     * @throws EDSException AUTHENTICATION_WARNING, if there is no token
     */
    public static Authentication request(final byte[] token) {
        throwConditionalException((token == null) || (token.length == 0),
                ReturnCode.AUTHENTICATION_WARNING, "The Session token is missing.");
        final Authentication request = new Authentication();
        request.setCredentialType(CredentialType.SESSION);
        request.setCredential(token);

        return request;
    }

    private static String featureNamed(final String name) {
        return "The feature '" + name + '\'';
    }

    private static String entryOfKind(final FeatureDeclaration.Kind kind) {
        return "An entry of the kind '" + kind.name() + '\'';
    }
}
