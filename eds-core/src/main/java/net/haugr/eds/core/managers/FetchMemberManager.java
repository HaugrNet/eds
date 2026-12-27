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
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import jakarta.persistence.EntityManager;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.dtos.Circle;
import net.haugr.eds.api.dtos.Member;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.core.enums.Permission;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.MemberDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;

/**
 * <p>Business Logic implementation for the EDS FetchMember request.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class FetchMemberManager extends AbstractManager<MemberDao, FetchMemberResponse, FetchMemberRequest> {

    public FetchMemberManager(final Settings settings, final EntityManager entityManager) {
        super(settings, new MemberDao(entityManager));
    }

    /**
     * {@inheritDoc}
     *
     * <p>Only the Member's own account: the client reads the flag there.</p>
     */
    @Override
    protected boolean allowedBeforeNewPassphrase(final FetchMemberRequest request) {
        return Objects.equals(request.getMemberId(), member.getExternalId());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FetchMemberResponse perform(final FetchMemberRequest request) {
        // Pre-checks, & destruction of credentials
        verifyRequest(request, Permission.FETCH_MEMBER);
        Arrays.fill(request.getCredential(), (byte) 0);

        final FetchMemberResponse response = new FetchMemberResponse();

        if (request.getMemberId() != null) {
            // The request is for a specific Member
            if (Objects.equals(request.getMemberId(), member.getExternalId())) {
                // If it is the Member itself, then the EDS should just return
                // the information already retrieved as part of the
                // Authentication/Authorization logic.
                addMemberToResponse(response, member);
                // Their settings for clients are theirs alone.
                response.getMembers().getFirst().setSettings(member.getSettings());
                // As is their vault (E2E.md).
                response.getMembers().getFirst().setVault(member.getVault());
                // Whether they have an account recovery code is theirs alone to see.
                response.getMembers().getFirst().setHasRecoveryKey(member.getRecoveryKey() != null);
                if (member.getRecoveryIssued() != null) {
                    response.getMembers().getFirst().setRecoveryIssued(member.getRecoveryIssued().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
                }
                response.setCircles(convertCircles(trustees));
            } else {
                final MemberEntity requestedMember = dao.find(MemberEntity.class, request.getMemberId());
                // No such Account exists, will simply return with an error.
                throwConditionalNullException(requestedMember,
                        ReturnCode.IDENTIFICATION_WARNING, "The requested Member cannot be found.");

                // Request is for a different Member...
                fetchSomeoneElse(response, requestedMember);
            }
        } else {
            final List<MemberEntity> members = dao.findAllAscending(MemberEntity.class, "name");
            response.setMembers(convertMembers(members, firstAdministratorId()));
        }

        return response;
    }

    /**
     * <p>When requesting to see information about a different Member, a set of
     * rules must be applied. Generally, the Stone Administrator can always see
     * all Accounts - however, for other Members, the rules to apply must follow
     * the rules defined via the Settings.</p>
     *
     * <p>If the {@link StandardSetting#SHOW_TRUSTEES}
     * flag is set, then the Member may view all Circles, which the Other Member
     * belongs to, and not just the ones both Members share. By default, these
     * Settings are set to True.</p>
     *
     * @param response  Response Object to fill
     * @param requested Requested Member to see if it may be viewed
     * @see StandardSetting#SHOW_TRUSTEES
     */
    private void fetchSomeoneElse(final FetchMemberResponse response, final MemberEntity requested) {
        if (member.getMemberRole() == MemberRole.ADMIN) {
            addMemberToResponse(response, requested);
            response.setCircles(findCirclesMemberBelongsTo(requested));
        } else {
            addMemberToResponse(response, requested);

            if (settings.hasShareTrustees()) {
                response.setCircles(findCirclesMemberBelongsTo(requested));
            } else {
                response.setCircles(findSharedCircles(member, requested));
            }
        }
    }

    private void addMemberToResponse(final FetchMemberResponse response, final MemberEntity memberEntity) {
        final List<Member> members = new ArrayList<>(1);
        members.add(convert(memberEntity, firstAdministratorId()));
        response.setMembers(members);
    }

    /** The internal Id of the Stone Administrator, or null on a stone without accounts. */
    private Long firstAdministratorId() {
        final MemberEntity first = stoneAdministrator();
        return (first != null) ? first.getId() : null;
    }

    private static List<Member> convertMembers(final Collection<MemberEntity> entities, final Long firstAdministratorId) {
        final List<Member> circles = new ArrayList<>(entities.size());

        for (final MemberEntity entity : entities) {
            circles.add(convert(entity, firstAdministratorId));
        }

        return circles;
    }

    private static Member convert(final MemberEntity entity, final Long firstAdministratorId) {
        final Member member = new Member();

        member.setMemberId(entity.getExternalId());
        member.setAccountName(entity.getName());
        member.setMemberRole(entity.getMemberRole());
        member.setFirstAdministrator(Objects.equals(entity.getId(), firstAdministratorId));
        member.setMustChangePassphrase(entity.isMustChangePassphrase());
        member.setDisplayName(entity.getDisplayName());
        member.setAvatar(entity.getAvatar());
        member.setPublicKey(entity.getMemberKey());
        member.setAdded(entity.getAdded());

        return member;
    }

    private List<Circle> findCirclesMemberBelongsTo(final MemberEntity requested) {
        final List<CircleEntity> entities = dao.findCirclesForMember(requested);
        final List<Circle> circles = new ArrayList<>(entities.size());
        for (final CircleEntity entity : entities) {
            final Circle circle = convert(entity, null);
            circles.add(circle);
        }

        return circles;
    }

    private List<Circle> findSharedCircles(final MemberEntity current, final MemberEntity requested) {
        final List<TrusteeEntity> circles = dao.findCirclesBothBelongTo(current, requested);

        return convertCircles(circles);
    }

    /**
     * Converts the Circles of the Trustee records. The Circles carry no shared
     * value, it is read with fetchCircles for one Circle, so no Circle Secret
     * is opened here.
     *
     * @param trustees The Trustee records
     * @return The Circles
     */
    private static List<Circle> convertCircles(final Collection<TrusteeEntity> trustees) {
        final List<Circle> circles = new ArrayList<>(trustees.size());
        for (final TrusteeEntity trustee : trustees) {
            circles.add(convert(trustee.getCircle(), null));
        }

        return circles;
    }
}
