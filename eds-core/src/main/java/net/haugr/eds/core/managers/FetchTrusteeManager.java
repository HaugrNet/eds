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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.api.common.TrustLevel;
import java.util.Objects;
import java.util.Map;
import java.util.HashMap;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.exceptions.IdentificationException;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.TrusteeDao;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS FetchTrustee request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class FetchTrusteeManager extends AbstractManager<TrusteeDao, FetchTrusteeResponse, FetchTrusteeRequest> {

    public FetchTrusteeManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new TrusteeDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FetchTrusteeResponse perform(final FetchTrusteeRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.FETCH_TRUSTEE);
        Arrays.fill(request.getCredential(), (byte) 0);

        final List<TrusteeEntity> found;
        final String memberId = request.getMemberId();
        final String circleId = request.getCircleId();

        // Let the check-hell begin. Three factors are important, the
        // MemberId, CircleId and if the Member is an administrator.
        if (circleId != null) {
            found = checkTrusteesForSpecificCircle(memberId, circleId);
        } else if (memberId != null) {
            found = checkTrusteesForSpecificMember(memberId);
        } else {
            found = dao.findTrusteesByMember(member.getExternalId());
        }

        // A list over several Circles has no secrets: each would cost the
        // unwrap of a Circle Secret, and others decide how many Circles a
        // Member is in.
        final Map<String, String> secrets = (circleId != null) ? openSecrets(found) : Map.of();
        final List<Trustee> currentTrustees = new ArrayList<>(found.size());
        for (final TrusteeEntity entity : found) {
            final Trustee trustee = convert(entity);
            trustee.setSecret(secrets.get(trustee.getMemberId()));
            currentTrustees.add(trustee);
        }

        final FetchTrusteeResponse response = new FetchTrusteeResponse();
        response.setTrustees(currentTrustees);

        return response;
    }

    private List<TrusteeEntity> checkTrusteesForSpecificCircle(final String memberId, final String circleId) {
        final List<TrusteeEntity> trustees;

        // The pre-checks will prevent that a Member who is no administrator
        // can access information about Circles of Trust for Circles
        // where there is no relation.
        if (memberId != null) {
            trustees = dao.findTrusteesByMemberAndCircle(memberId, circleId);
            throwConditionalException(trustees.isEmpty(),
                    ReturnCode.IDENTIFICATION_WARNING, "Unable to find any relation between given Circle & Member Id's.");
        } else {
            // Read first, as the list names its Circle only by the ID. A Circle whose last Trustee was deleted has an empty list.
            final CircleEntity circle = dao.find(CircleEntity.class, circleId);
            throwConditionalException(circle == null,
                    ReturnCode.IDENTIFICATION_WARNING, "The requested Circle cannot be found.");
            trustees = dao.findTrusteesByCircle(circleId);
        }

        return trustees;
    }

    private List<TrusteeEntity> checkTrusteesForSpecificMember(final String memberId) {
        final List<TrusteeEntity> trustees;

        if (member.getMemberRole() == MemberRole.ADMIN) {
            // If information about a specific member is inquired,
            // then it is only permitted to be made by an
            // administrator. The Member is read first, as the list
            // names them only by the ID.
            final MemberEntity requested = dao.find(MemberEntity.class, memberId);
            trustees = (requested == null) ? List.of() : dao.findTrusteesByMember(memberId);
            throwConditionalException(trustees.isEmpty(),
                    ReturnCode.IDENTIFICATION_WARNING, "Unable to find any Trustee information for the given Member Id.");
        } else if (memberId.equals(member.getExternalId())) {
            // Exception to the rule is if the requesting user is
            // inquiring about themselves.
            trustees = dao.findTrusteesByMember(memberId);
        } else {
            throw new IdentificationException("Requesting Member is not authorized to inquire about other Member's.");
        }

        return trustees;
    }

    /**
     * Opens the secrets (E2E.md) which the requesting Member may see of the
     * given Trustees of the requested Circle: their own, and for an
     * administrator of the Circle all. That takes the requesting Member's own
     * Trustee record of the Circle, which the authorization has found; one who
     * has none, as the Stone Administrator, sees no secret. The Circle Secret
     * is unwrapped once (twice beside a rotation), and only if there is a secret to open.
     *
     * @param found The Trustees of the requested Circle which are returned
     * @return The secrets by the external MemberId
     */
    private Map<String, String> openSecrets(final List<TrusteeEntity> found) {
        final Map<String, String> secrets = new HashMap<>();

        for (final TrusteeEntity own : trustees) {
            final boolean administrator = TrustLevel.getLevels(TrustLevel.ADMIN).contains(own.getTrustLevel());
            final List<TrusteeEntity> readable = found.stream()
                    .filter(entity -> entity.getExternalKey() != null)
                    .filter(entity -> administrator || Objects.equals(entity.getMember().getExternalId(), member.getExternalId()))
                    .toList();
            if (!readable.isEmpty()) {
                // By the key of each row: a rotation which began since the own row was read has sealed the others with the next secret.
                final Map<Long, SecretEDSKey> circleKeys = new HashMap<>();
                for (final TrusteeEntity entity : readable) {
                    final SecretEDSKey circleKey = circleKeys.computeIfAbsent(entity.getKey().getId(), keyId -> unwrapCircleKey(own, keyId));
                    secrets.put(entity.getMember().getExternalId(), openTrusteeSecret(circleKey, entity));
                }
            }
        }

        return secrets;
    }

    private static Trustee convert(final TrusteeEntity entity) {
        final Trustee trustee = new Trustee();

        trustee.setMemberId(entity.getMember().getExternalId());
        trustee.setAccountName(entity.getMember().getName());
        trustee.setDisplayName(entity.getMember().getDisplayName());
        trustee.setAvatar(entity.getMember().getAvatar());
        trustee.setPublicKey(entity.getMember().getMemberKey());
        trustee.setCircleId(entity.getCircle().getExternalId());
        trustee.setCircleName(entity.getCircle().getName());
        trustee.setCircleAvatar(entity.getCircle().getAvatar());
        trustee.setTrustLevel(entity.getTrustLevel());
        trustee.setChanged(entity.getAltered());
        trustee.setAdded(entity.getAdded());

        return trustee;
    }
}
