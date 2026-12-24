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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import net.haugr.eds.api.TestUtilities;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.NameRule;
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

    /** Marks in the wrong order, which the normaliser of the JDK sorts in the square of their number: many seconds. */
    private static final String MANY_MARKS = "a" + "\u0301".repeat(50_000) + "\u0316".repeat(50_000);
    private static final Duration TIME_LIMIT = Duration.ofSeconds(2);

    private static Stream<Arguments> forbidden() {
        return Stream.of(
                Arguments.of("zero-width space", "bob\u200B"),
                Arguments.of("zero-width joiner at the end", "bob\u200D"),
                Arguments.of("right-to-left override", "bo\u202Eb"),
                Arguments.of("bidi isolate", "bo\u2066b"),
                Arguments.of("NUL", "bob\u0000"),
                Arguments.of("newline", "x\nFORGED-CREATE"),
                Arguments.of("tab inside", "a\tb"),
                Arguments.of("DEL", "a\u007Fb"),
                Arguments.of("C1 control", "a\u0085b"),
                Arguments.of("lone high surrogate", "a\uD800"),
                Arguments.of("lone low surrogate", "a\uDC00b"),
                Arguments.of("private use", "a\uE000"),
                Arguments.of("unassigned", "a\u0378"),
                Arguments.of("only a no-break space", "\u00A0"),
                Arguments.of("only a control character", "\u0000"),
                Arguments.of("empty", ""),
                Arguments.of("spaces", "   "));
    }

    private static Stream<Arguments> lookAlikes() {
        return Stream.of(
                Arguments.of("no-break space inside", "ali\u00A0ce"),
                Arguments.of("figure space inside", "ali\u2007ce"),
                Arguments.of("narrow no-break space inside", "ali\u202Fce"),
                Arguments.of("ideographic space inside", "ali\u3000ce"),
                Arguments.of("en quad inside", "ali\u2000ce"),
                Arguments.of("line separator inside", "ali\u2028ce"),
                Arguments.of("paragraph separator inside", "ali\u2029ce"),
                Arguments.of("two spaces in a row", "alice  hansen"),
                Arguments.of("Hangul filler", "alice\u3164"),
                Arguments.of("Hangul choseong filler", "\u115Falice"),
                Arguments.of("half-width Hangul filler", "ali\uFFA0ce"),
                Arguments.of("blank Braille pattern", "alice\u2800"),
                Arguments.of("variation selector 15", "alice\ufe0e"),
                Arguments.of("variation selector 16", "alice\ufe0f"),
                Arguments.of("variation selector 17", "alice\udb40\udd00"),
                Arguments.of("combining grapheme joiner", "fr\u034fed"),
                Arguments.of("two combining grapheme joiners", "fred\u034f\u034f"),
                Arguments.of("Khmer inherent vowel", "gina\u17b4"),
                Arguments.of("Mongolian free variation selector", "gina\u180b"),
                Arguments.of("musical null notehead", "gina\ud834\udd59"),
                Arguments.of("enclosing keycap", "gina\u20e3"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lookAlikes")
    void testALookAlikeAccountNameIsRefused(final String description, final String name) {
        assertTrue(createMember(name).get(Constants.FIELD_NEW_ACCOUNT_NAME).startsWith("The account name "), description);

        final ProcessMemberRequest invite = new ProcessMemberRequest();
        invite.setAccountName(Constants.ADMIN_ACCOUNT);
        invite.setCredential(TestUtilities.convert(Constants.ADMIN_ACCOUNT));
        invite.setAction(Action.INVITE);
        invite.setNewAccountName(name);
        assertTrue(invite.validate().containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), description);

        final ProcessMemberRequest rename = new ProcessMemberRequest();
        rename.setCredential(TestUtilities.convert("token"));
        rename.setAction(Action.UPDATE);
        rename.setNewAccountName(name);
        assertTrue(rename.validate().containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), description);

        assertFalse(AbstractRequest.isValidAccountName(name), description);
    }

    @Test
    void testEverySpaceOfUnicodeAroundANameIsRemoved() {
        assertEquals("alice", AbstractRequest.normalisedName("\u00A0alice\u202F"));
        assertEquals("alice", AbstractRequest.normalisedName("\u3000\u2007 alice\u2029\n"));
        assertEquals("", AbstractRequest.normalisedName("\u00A0\u2007"));
        // So a name with them around it is the name without them.
        assertFalse(createMember("alice\u00A0").containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
        assertTrue(AbstractRequest.isValidAccountName("\u00A0alice "));
    }

    @Test
    void testTheRuleOfAnAccountName() {
        assertTrue(AbstractRequest.isValidAccountName("Alice Hansen"));
        assertFalse(AbstractRequest.isValidAccountName(null));
        assertFalse(AbstractRequest.isValidAccountName("\u00A0 "));
        assertFalse(AbstractRequest.isValidAccountName("e".repeat(Constants.MAX_NAME_LENGTH + 1)));
        assertFalse(AbstractRequest.isValidAccountName("bob\u200B"));
        // A Circle name tells one Circle from another, so it has plain spaces only: a no-break space or two spaces are refused.
        for (final String name : new String[] {"Hansen\u00A0family", "Project  Phoenix", "Project\u3000Phoenix"}) {
            final Map<String, String> errors = circleNamed(name).validate();
            assertEquals("The name " + NameRule.SPACE + '.', errors.get(Constants.FIELD_CIRCLE_NAME), name);
        }
        assertFalse(circleNamed("Hansen family").validate().containsKey(Constants.FIELD_CIRCLE_NAME));
        // A Data Object name is a label: any space is accepted here (the stone writes it as one plain space), a tab is not.
        for (final String name : new String[] {"Screenshot 10.00\u202FAM", "a  b"}) {
            assertFalse(dataNamed(name).validate().containsKey(Constants.FIELD_DATA_NAME), name);
        }
        assertEquals("The name " + NameRule.INVISIBLE + '.', dataNamed("a\tb").validate().get(Constants.FIELD_DATA_NAME));
        // A DataType name is an identity.
        final ProcessDataTypeRequest type = new ProcessDataTypeRequest();
        type.setCredential(TestUtilities.convert("token"));
        type.setAction(Action.PROCESS);
        type.setTypeName("my\u00A0type");
        type.setType("text");
        assertEquals("The name " + NameRule.SPACE + '.', type.validate().get(Constants.FIELD_TYPENAME));
    }

    @Test
    void testTheNewBoundsReachEveryKindOfName() {
        final String stack = "x\u0301\u0300\u0323\u0307\u0308";
        assertFalse(AbstractRequest.isValidAccountName(stack));
        assertFalse(AbstractRequest.isValidAccountName("alice\uFFFC"));
        assertFalse(AbstractRequest.isValidAccountName("alice\u303F"));
        assertEquals("The name " + NameRule.MARK_STACK + '.', circleNamed(stack).validate().get(Constants.FIELD_CIRCLE_NAME));
        assertEquals("The name " + NameRule.INVISIBLE + '.', circleNamed("alice\uFFFC").validate().get(Constants.FIELD_CIRCLE_NAME));
        assertEquals("The name " + NameRule.MARK_STACK + '.', dataNamed(stack).validate().get(Constants.FIELD_DATA_NAME));
        assertEquals("The name " + NameRule.INVISIBLE + '.', dataNamed("alice\uD80D\uDC41").validate().get(Constants.FIELD_DATA_NAME));
    }

    private static ProcessCircleRequest circleNamed(final String name) {
        final ProcessCircleRequest circle = new ProcessCircleRequest();
        circle.setCredential(TestUtilities.convert("token"));
        circle.setAction(Action.CREATE);
        circle.setCircleName(name);

        return circle;
    }

    private static ProcessDataTypeRequest typeNamed(final String name) {
        final ProcessDataTypeRequest type = new ProcessDataTypeRequest();
        type.setCredential(TestUtilities.convert("token"));
        type.setAction(Action.PROCESS);
        type.setTypeName(name);
        type.setType("text/plain");

        return type;
    }

    private static ProcessDataRequest dataNamed(final String name) {
        final ProcessDataRequest data = new ProcessDataRequest();
        data.setCredential(TestUtilities.convert("token"));
        data.setAction(Action.UPDATE);
        data.setDataId("0123456789abcdef0123456789abcdef");
        data.setDataName(name);

        return data;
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
    @ValueSource(strings = {"Alice", "Alice Hansen", "Åse Øster", "é", "e\u0301", "名前", "Bob 🐦", "O'Neil-Smith", "a.b_c", "Ａｌｉｃｅ"})
    void testOrdinaryNamesAreAccepted(final String name) {
        assertFalse(createMember(name).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME), name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u3164", "\u115F\u1160", "admin\u2800", "fred\u034F", "Fred\uFE0E", "\u2800", "\u00A0\u034F", "\u0301"})
    void testADisplayNameIsNeverEmptyToTheEye(final String displayName) {
        assertTrue(updateDisplayName(displayName).containsKey(Constants.FIELD_DISPLAY_NAME), displayName);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alice", "Mom ❤\uFE0F", "👩\u200D💻 Ada", "Zoe\u0308", "न\u093Fक\u093Fत\u093E"})
    void testADisplayNameMayHaveEmojiSequencesAndMarks(final String displayName) {
        assertFalse(updateDisplayName(displayName).containsKey(Constants.FIELD_DISPLAY_NAME), displayName);
    }

    private static Map<String, String> updateDisplayName(final String displayName) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setCredential(TestUtilities.convert("token"));
        request.setAction(Action.UPDATE);
        request.setDisplayName(displayName);

        return request.validate();
    }

    @Test
    void testOtherNamesFollowTheRuleOfEveryName() {
        final ProcessCircleRequest circle = new ProcessCircleRequest();
        circle.setCredential(TestUtilities.convert("token"));
        circle.setAction(Action.CREATE);
        circle.setCircleName("family\u034F");
        assertEquals("The name " + NameRule.INVISIBLE + '.', circle.validate().get(Constants.FIELD_CIRCLE_NAME));
        circle.setCircleName("family ❤\uFE0F");
        assertFalse(circle.validate().containsKey(Constants.FIELD_CIRCLE_NAME));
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
        assertFalse(createMember("e\u0301".repeat(Constants.MAX_NAME_LENGTH)).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
    }

    @Test
    void testAVeryLongNameOfMarksIsRefusedAtOnce() {
        assertAll(
                () -> assertEquals("The newAccountName may not exceed 75 characters.",
                        assertTimeout(TIME_LIMIT, () -> createMember(MANY_MARKS)).get(Constants.FIELD_NEW_ACCOUNT_NAME)),
                () -> assertFalse(assertTimeout(TIME_LIMIT, () -> AbstractRequest.isValidAccountName(MANY_MARKS))),
                () -> assertEquals("The circleName may not exceed 75 characters.",
                        assertTimeout(TIME_LIMIT, () -> circleNamed(MANY_MARKS).validate()).get(Constants.FIELD_CIRCLE_NAME)),
                () -> assertEquals("The new name of the Data Object is invalid.",
                        assertTimeout(TIME_LIMIT, () -> dataNamed(MANY_MARKS).validate()).get(Constants.FIELD_DATA_NAME)),
                () -> assertEquals("The name of the DataType is missing or invalid.",
                        assertTimeout(TIME_LIMIT, () -> typeNamed(MANY_MARKS).validate()).get(Constants.FIELD_TYPENAME)));
    }

    @Test
    void testTheLongestNamesAreAcceptedDecomposed() {
        // One character as u, a diaeresis and an acute accent: three units for each.
        final String account = "u\u0308\u0301".repeat(Constants.MAX_NAME_LENGTH);
        assertFalse(createMember(account).containsKey(Constants.FIELD_NEW_ACCOUNT_NAME));
        assertTrue(AbstractRequest.isValidAccountName(account));
        assertFalse(circleNamed(account).validate().containsKey(Constants.FIELD_CIRCLE_NAME));
        assertFalse(typeNamed(account).validate().containsKey(Constants.FIELD_TYPENAME));
        final String data = "u\u0308\u0301".repeat(Constants.MAX_DATA_NAME_LENGTH);
        assertFalse(dataNamed(data).validate().containsKey(Constants.FIELD_DATA_NAME));
        assertTrue(dataNamed(data + 'x').validate().containsKey(Constants.FIELD_DATA_NAME));
        // The spaces around a name don't count, however many they are.
        final String around = " ".repeat(5_000);
        assertFalse(dataNamed(around + data + around).validate().containsKey(Constants.FIELD_DATA_NAME));
    }

    @Test
    void testNormalisedName() {
        assertEquals("é", AbstractRequest.normalisedName("e\u0301"));
        assertEquals("é", AbstractRequest.normalisedName("  é\n"));
        assertEquals(AbstractRequest.normalisedName("é"), AbstractRequest.normalisedName("e\u0301"));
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
