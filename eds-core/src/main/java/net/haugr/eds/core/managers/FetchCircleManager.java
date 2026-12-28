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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.CircleRotation;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.Status;
import net.haugr.eds.core.model.RotationDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS FetchCircle request.</p>
 *
 * <p>A list of Circles carries no shared value, so it costs no unwrap of a
 * Circle Secret per chamber. One Circle, asked for by its Id, carries the
 * shared value if the requester is a Trustee of it.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class FetchCircleManager extends AbstractManager<RotationDao, FetchCircleResponse, FetchCircleRequest> {

    public FetchCircleManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new RotationDao(entityManager));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FetchCircleResponse perform(final FetchCircleRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.FETCH_CIRCLE, circleIdOf(request));
        Arrays.fill(request.getCredential(), (byte) 0);

        final FetchCircleResponse response = new FetchCircleResponse();

        if (request.getCircleId() != null) {
            response.setCircles(fetchOneCircle(request.getCircleId()));
        } else if ((member.getMemberRole() == MemberRole.ADMIN) || settings.hasShowAllCircles()) {
            response.setCircles(fetchCirclesForAdmin());
        } else {
            response.setCircles(fetchMemberCircles());
        }

        return response;
    }

    /** The Circle which the request names, null if there is none; that there is a request is checked with its account. */
    private static String circleIdOf(final FetchCircleRequest request) {
        return (request != null) ? request.getCircleId() : null;
    }

    private List<Circle> fetchCirclesForAdmin() {
        final List<CircleEntity> entities = dao.findAllAscending(CircleEntity.class, "name");
        final List<Circle> circles = new ArrayList<>(entities.size());

        for (final CircleEntity entity : entities) {
            circles.add(convert(entity, null));
        }
        addRotations(entities, circles);

        return circles;
    }

    private List<Circle> fetchMemberCircles() {
        final List<CircleEntity> entities = new ArrayList<>(trustees.size());
        final List<Circle> circles = new ArrayList<>(trustees.size());

        for (final TrusteeEntity trustee : trustees) {
            entities.add(trustee.getCircle());
            circles.add(convert(trustee.getCircle(), null));
        }
        addRotations(entities, circles);
        // By name, like the list of all Circles, regardless of the case.
        circles.sort(java.util.Comparator.comparing((Circle circle) -> circle.getCircleName().toLowerCase(java.util.Locale.ROOT)));

        return circles;
    }

    /**
     * Adds what the Circles tell about the rotation of their Circle Secrets
     * (RUNTIME.md, "Rotating a Circle Secret"): when the current secret was
     * made, when the next rotation is due, and the rotation under way.
     *
     * @param entities The Circles
     * @param circles  Their DTOs, in the same order
     */
    private void addRotations(final List<CircleEntity> entities, final List<Circle> circles) {
        // The retiring secrets first: a secret which retires after that is not told as the previous one yet. The
        // other way round, it would be read as the active one and as the retiring one, and its objects counted twice.
        final Map<Long, KeyEntity> retiring = byCircle(dao.findKeys(entities, Status.RETIRING));
        final Map<Long, KeyEntity> active = byCircle(dao.findKeys(entities, Status.ACTIVE));
        // While the secret is rotated, all content of the Circle is on the previous or the current one; counted on
        // the keys, by their index, not by a join through all Metadata of the Circle, and both at once, as the
        // rotation moves the objects from one to the other meanwhile.
        final List<KeyEntity> rotated = Stream.concat(
                retiring.values().stream(),
                retiring.keySet().stream().filter(active::containsKey).map(active::get)).toList();
        final Map<Long, Long> counts = dao.countDataOnKeys(rotated);
        for (int i = 0; i < entities.size(); i++) {
            final CircleEntity entity = entities.get(i);
            final Circle circle = circles.get(i);
            final KeyEntity current = active.get(entity.getId());
            circle.setSecretRotated((current != null) ? current.getAdded() : null);
            circle.setRotationDue(entity.getRotateCircleKeyDue());
            final KeyEntity previous = retiring.get(entity.getId());
            if (previous != null) {
                final CircleRotation rotation = new CircleRotation();
                final long done = (current != null) ? counts.getOrDefault(current.getId(), 0L) : 0;
                rotation.setStarted(circle.getSecretRotated());
                rotation.setObjects(done + counts.getOrDefault(previous.getId(), 0L));
                rotation.setObjectsDone(done);
                circle.setRotation(rotation);
            }
        }
    }

    private static Map<Long, KeyEntity> byCircle(final List<KeyEntity> keys) {
        final Map<Long, KeyEntity> map = HashMap.newHashMap(keys.size());
        for (final KeyEntity key : keys) {
            map.put(key.getCircle().getId(), key);
        }
        return map;
    }

    private List<Circle> fetchOneCircle(final String circleId) {
        final TrusteeEntity own = trustees.stream()
                .filter(trustee -> circleId.equals(trustee.getCircle().getExternalId()))
                .findFirst()
                .orElse(null);

        final CircleEntity entity;
        if (own != null) {
            entity = own.getCircle();
        } else if ((member.getMemberRole() == MemberRole.ADMIN) || settings.hasShowAllCircles()) {
            entity = dao.find(CircleEntity.class, circleId);
        } else {
            entity = null;
        }
        throwConditionalNullException(entity, ReturnCode.IDENTIFICATION_WARNING, "No Circle could be found with the given Id.");

        // Only a Trustee gets the shared value, and only here, for one Circle.
        final Circle circle = convert(entity, (own != null) ? decryptExternalKey(own) : null);
        addRotations(List.of(entity), List.of(circle));

        return new ArrayList<>(List.of(circle));
    }
}
