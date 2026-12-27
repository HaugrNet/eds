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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Which operations only read, so that a large answer to them may be refused as busy: each operation of the API is named here, so a
 * new one fails until somebody has said which it is. An operation which writes and is refused after it was done would be repeated.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AnswerPlacesTest {

    private static final List<String> READS = List.of(
            "CircleFeatureService.getCircleFeatures", "CircleFeatureService.getEntries", "CircleFeatureService.getEntry", "CircleFeatureService.getEntryCount",
            "CircleService.fetch", "CircleService.getCircleById", "CircleService.getCircleTrustees", "CircleService.getCircles",
            "DataService.fetch", "DataService.getData", "DataService.getDataById",
            "DataTypeService.fetch", "DataTypeService.getDataTypes",
            "FeatureService.getFeatures",
            "MemberService.fetch", "MemberService.getMemberById", "MemberService.getMembers",
            "SanityService.sanitized",
            "StatusService.getStatus", "StatusService.getStatusKeys",
            "TrusteeService.fetch");
    // Also the small answers which nobody measures: the version, whether a Member is known, and the description of the API. The content of
    // an object has a place of the streams.
    private static final List<String> NEVER_REFUSED = List.of(
            "AuthenticatedService.authenticated",
            "CircleFeatureService.deleteCircleFeature", "CircleFeatureService.deleteEntry", "CircleFeatureService.postEntry",
            "CircleFeatureService.putCircleFeature", "CircleFeatureService.putEntry", "CircleFeatureService.putEntryClosed",
            "CircleService.create", "CircleService.delete", "CircleService.deleteCircleTrusteeById", "CircleService.postCircles",
            "CircleService.putCircleById", "CircleService.putCircleRotation", "CircleService.putCircleSecrets", "CircleService.putCircleTrusteeById",
            "CircleService.rotate", "CircleService.update",
            "DataService.add", "DataService.copy", "DataService.createDownloadToken", "DataService.delete", "DataService.deleteDataById",
            "DataService.downloadContent", "DataService.move", "DataService.postData", "DataService.postDataCopy", "DataService.postDataMove",
            "DataService.putDataById", "DataService.putThumbnail", "DataService.update", "DataService.uploadContent",
            "DataTypeService.delete", "DataTypeService.deleteDataTypeByName", "DataTypeService.process", "DataTypeService.putDataTypeByName",
            "FeatureService.declareFeature", "FeatureService.deleteFeature", "FeatureService.putFeature",
            "MasterKeyRotationService.rotate", "MasterKeyService.masterKey",
            "MemberService.alter", "MemberService.create", "MemberService.delete", "MemberService.invalidate",
            "MemberService.invite", "MemberService.login", "MemberService.logout", "MemberService.recovery", "MemberService.rotateKeys", "MemberService.update",
            "SpecificationService.specification",
            "StatusService.deleteStatusKey", "StatusService.postStatusKey",
            "TrusteeService.add", "TrusteeService.alter", "TrusteeService.remove", "TrusteeService.secrets",
            "VersionService.version");
    // Reads and writes with one method: the request tells which.
    private static final String BOTH = "SettingService.settings";

    @Test
    void testEveryOperationIsSortedAndOnlyTheReadsMayBeRefused() throws IOException, ClassNotFoundException {
        assertEquals(Stream.of(READS, NEVER_REFUSED, List.of(BOTH)).flatMap(List::stream).sorted().toList(),
                BodyClassTableTest.operationNames().stream().sorted().toList());

        READS.forEach(operation -> assertTrue(AnswerPlaces.isRead(method(operation), false), operation));
        NEVER_REFUSED.forEach(operation -> assertFalse(AnswerPlaces.isRead(method(operation), false), operation));
        assertTrue(AnswerPlaces.isRead(method(BOTH), false));
        assertFalse(AnswerPlaces.isRead(method(BOTH), true));
    }

    private static String method(final String operation) {
        return operation.substring(operation.indexOf('.') + 1);
    }
}
