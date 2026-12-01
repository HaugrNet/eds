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
package net.haugr.eds.api.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.stream.Stream;
import net.haugr.eds.api.TestUtilities;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The names of accounts, Circles, Data Objects and DataTypes are checked by
 * one rule: trimmed, in normal form C, not empty, without control, format,
 * unassigned, private-use or surrogate code points.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NameValidationTest {

    private static Stream<Arguments> forbidden() {
        return Stream.of(
                Arguments.of("zero-width space", "bob\u200B"),
                Arguments.of("zero-width joiner inside", "bo\u200Db"),
                Arguments.of("right-to-left override", "bo\u202Eb"),
                Arguments.of("bidi isolate", "bo\u2066b"),
                Arguments.of("NUL", "bob\u0000"),
                Arguments.of("newline", "x\nFORGED-CREATE"),
                Arguments.of("tab inside", "a\tb"),
                Arguments.of("DEL", "a\u007Fb"),
                Arguments.of("C1 control", "a\u0085b"),
                Arguments.of("lone high surrogate", "a\uD800"),
                Arguments.of("lone low surrogate", "a\uDC00b"),
                Arguments.of("private use", "a"),
                Arguments.of("unassigned", "a͸"),
                Arguments.of("only a no-break space", " "),
                Arguments.of("only a control character", "\u0000"),
                Arguments.of("empty", ""),
                Arguments.of("spaces", "   "));
    }

    private static Map<String, String> createMember(final String name) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.CREATE);
        request.setNewAccountName(name);
        request.setNewCredential(TestUtilities.convert("A passphrase 1!"));

        return request.validate();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbidden")
    void testAccountNameIsRefused(final String description, final String name) {
        assertTrue(createMember(name).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), description);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbidden")
    void testInviteIsRefused(final String description, final String name) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);

        assertTrue(request.validate().containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), description);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbidden")
    void testCircleNameIsRefused(final String description, final String name) {
        final ProcessCircleRequest request = new ProcessCircleRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.CREATE);
        request.setCircleName(name);

        assertTrue(request.validate().containsKey(Constants.FIELD_CIRCLE_NAME), description);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbidden")
    void testDataNameIsRefused(final String description, final String name) {
        final ProcessDataRequest request = new ProcessDataRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.ADD);
        request.setCircleId("6a9c4a5e-0a39-4d4a-b0a1-2c4e8c0a7d11");
        request.setDataName(name);

        assertTrue(request.validate().containsKey(Constants.FIELD_DATA_NAME), description);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbidden")
    void testDataTypeNameIsRefused(final String description, final String name) {
        final ProcessDataTypeRequest request = new ProcessDataTypeRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.PROCESS);
        request.setTypeName(name);
        request.setType("text/plain");

        assertTrue(request.validate().containsKey(Constants.FIELD_TYPENAME), description);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alice", "Alice Hansen", "Åse Øster", "é", "é", "名前", "Bob 🐦", "O'Neil-Smith", "a.b_c", "Ａｌｉｃｅ"})
    void testOrdinaryNamesAreAccepted(final String name) {
        assertFalse(createMember(name).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), name);
    }

    @Test
    void testRenameWithNothingMeansUnchanged() {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.UPDATE);
        request.setNewAccountName("  ");

        assertTrue(request.validate().isEmpty());

        request.setNewAccountName("bob\u200B");
        assertTrue(request.validate().containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
    }

    @Test
    void testLengthIsOfTheNormalisedName() {
        final String max = "e".repeat(Constants.MAX_NAME_LENGTH);
        assertFalse(createMember(" " + max + " ").containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
        assertTrue(createMember(max + "e").containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
        // 75 letters with a combining accent are 75 characters once composed, but 150 decomposed.
        assertFalse(createMember("é".repeat(Constants.MAX_NAME_LENGTH)).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
    }

    @Test
    void testNormalisedName() {
        assertEquals("é", AbstractRequest.normalisedName("é"));
        assertEquals("é", AbstractRequest.normalisedName("  é\n"));
        assertEquals(AbstractRequest.normalisedName("é"), AbstractRequest.normalisedName("é"));
    }

    @Test
    void testPublicKeyHasTheCharactersOfAnEncodedKey() {
        assertTrue(updateWithKey("eds-e2e:1:1:AbC-_09+/=.").isEmpty());
        assertTrue(updateWithKey("").isEmpty());
        assertTrue(updateWithKey("junk with spaces").containsKey(Constants.FIELD_PUBLIC_KEY));
        assertTrue(updateWithKey("<img src=x onerror=alert(1)>").containsKey(Constants.FIELD_PUBLIC_KEY));
        assertTrue(updateWithKey("key\u0000").containsKey(Constants.FIELD_PUBLIC_KEY));
        assertTrue(updateWithKey("key\n").containsKey(Constants.FIELD_PUBLIC_KEY));
    }

    private static Map<String, String> updateWithKey(final String key) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.UPDATE);
        request.setPublicKey(key);

        return request.validate();
    }
}
