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

import java.io.Serial;
import java.io.Serializable;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.NameRule;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>This Class contains checks for different fields that are used as part of
 * the input and output Objects. Reason for having this, is because it is
 * important that all data is 100% reliable when it is coming in so it can be
 * processed correctly without any errors occurring.</p>
 *
 * <p>Although all Classes and Fields are annotated with the necessary checks,
 * this is not a guarantee that the data will also correctly be passed through,
 * since different frameworks may choose to discard the Annotated requirements
 * or have flaws. Hence, this PoJo approach will act as a last line of defense
 * before data is being processed.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
// Only holds validation helpers and no fields, so it isn't part of the API schema.
@Schema(hidden = true)
public abstract class AbstractRequest implements Serializable {

    /**
     * {@link Constants#SERIAL_VERSION_UID}.
     */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /** The answer to an account name which isn't plain, see {@link #isPlainAccountName(String)}. */
    public static final String ACCOUNT_NAME_NOT_PLAIN = "An account name has no invisible character (no format character, variation selector, "
            + "Hangul filler or other default-ignorable character), no space but the plain space and never two in a row, "
            + "and each combining mark follows a letter or digit.";

    /**
     * Default Constructor.
     */
    protected AbstractRequest() {
    }

    /**
     * Simple Validation method, which checks if the required values are usable
     * or not.
     *
     * @return Map with Fields and error information
     */
    public abstract Map<String, String> validate();

    /**
     * <p>Checks that the given Object is not null, if so - then the given
     * message will be added to the error map, using the field as a key.</p>
     *
     * @param errors  Error Map
     * @param field   Key for the Error Map
     * @param value   The value Object to check
     * @param message Message to add to Error Map if validation failed
     */
    protected static void checkNotNull(final Map<String, String> errors, final String field, final Object value, final String message) {
        if (value == null) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks a byte array to ensure that it is neither null nor empty,
     * if the validation failed, then the given message will be added to the
     * error map with the field as a key.</p>
     *
     * @param errors  Error Map
     * @param field   Key for the Error Map
     * @param value   The byte array to check
     * @param message Message to add to Error Map if validation failed
     */
    protected static void checkNotNullOrEmpty(final Map<String, String> errors, final String field, final byte[] value, final String message) {
        if ((value == null) || (value.length == 0)) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks that a byte array, if given, is not longer than the given
     * maximum, if it is, then the given message will be added to the error map
     * with the field as a key.</p>
     *
     * @param errors    Error Map
     * @param field     Key for the Error Map
     * @param value     The byte array to check, may be null
     * @param maxLength The maximum length the byte array may have
     * @param message   Message to add to Error Map if validation failed
     */
    protected static void checkNotTooLong(final Map<String, String> errors, final String field, final byte[] value, final int maxLength, final String message) {
        if ((value != null) && (value.length > maxLength)) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks if the given String is neither null nor empty, if the check
     * failed, then the given message will be added to the error map using the
     * field as a key.</p>
     *
     * @param errors  Error Map
     * @param field   Key for the Error Map
     * @param value   The String to check that it is neither null nor empty
     * @param message Message to add to Error Map if validation failed
     * @see #isEmpty(String)
     */
    protected static void checkNotNullOrEmpty(final Map<String, String> errors, final String field, final String value, final String message) {
        if ((value == null) || isEmpty(value)) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks that the given String is neither null, empty, nor too long. The
     * method is a shorthand method invoking the
     * {@link #checkNotNullOrEmpty(Map, String, String, String)} &amp;
     * {@link #checkNotTooLong(Map, String, String, int, String)} methods.</p>
     *
     * @param errors    Error Map
     * @param field     Key for the Error Map
     * @param value     The value Object to check
     * @param maxLength The maximum length the given String may have
     * @param message   Message to add to Error Map if validation failed
     * @see #checkNotNullOrEmpty(Map, String, String, String)
     * @see #checkNotTooLong(Map, String, String, int, String)
     */
    protected static void checkNotNullEmptyOrTooLong(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message) {
        checkNotNullOrEmpty(errors, field, value, message);
        checkNotTooLong(errors, field, value, maxLength, message);
    }

    /**
     * <p>Checks that the given String is neither null, nor that the trimmed
     * version of the String exceeds the given maximum length. If the validation
     * failed, then the message will be added to the error map, using the field
     * as a key.</p>
     *
     * @param errors    Error Map
     * @param field     Key for the Error Map
     * @param value     The String to check
     * @param maxLength The max length for the given String value
     * @param message   Message to add to Error Map if validation failed
     */
    protected static void checkNotTooLong(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message) {
        if ((value != null) && (value.trim().length() > maxLength)) {
            errors.put(field, message);
        }
    }

    /**
     * Checks that a text which is stored as it is given, with the spaces around it, is not longer than the given
     * maximum; {@link #checkNotTooLong(Map, String, String, int, String)} is for those which are trimmed.
     *
     * @param errors    Error Map
     * @param field     Key for the Error Map
     * @param value     The String to check, may be null
     * @param maxLength The maximum length the String may have
     * @param message   Message to add to Error Map if validation failed
     */
    protected static void checkStoredLength(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message) {
        if ((value != null) && (value.length() > maxLength)) {
            errors.put(field, message);
        }
    }

    /**
     * Checks a display name, if given: after trimming (leading and trailing
     * white space removed, see {@link #trimmedDisplayName(String)}) it has 1
     * to {@link Constants#MAX_DISPLAY_NAME_LENGTH} characters and follows the
     * rule of every name the stone shows ({@link NameRule}): something
     * visible (a name of nothing but spaces, such as no-break spaces, which
     * trimming leaves, is empty), nothing invisible but the parts of an emoji
     * sequence, no combining mark on nothing. It need not be unique.
     *
     * @param errors Map to add the error to
     * @param value  The display name, may be null
     */
    protected static void checkValidDisplayName(final Map<String, String> errors, final String value) {
        if (value == null) {
            return;
        }
        final String trimmed = trimmedDisplayName(value);
        if (trimmed.codePoints().allMatch(Character::isSpaceChar) || (trimmed.length() > Constants.MAX_DISPLAY_NAME_LENGTH)) {
            errors.put(Constants.FIELD_DISPLAY_NAME, "The display name must have 1 to " + Constants.MAX_DISPLAY_NAME_LENGTH + " characters, not counting white space around it.");
        } else {
            final String flaw = NameRule.flaw(trimmed, NameRule.Kind.LABEL);
            if (flaw != null) {
                errors.put(Constants.FIELD_DISPLAY_NAME, "The display name " + flaw + '.');
            }
        }
    }

    /**
     * The display name as it is checked and as it must be stored: with the
     * white space around it removed.
     *
     * @param value The display name, not null
     * @return The trimmed display name
     */
    public static String trimmedDisplayName(final String value) {
        return value.strip();
    }

    /**
     * Checks a name, if given (the account, Circle, Data Object and DataType
     * names): after {@link #normalisedName(String)} (trimmed, in Unicode
     * normal form C) it has 1 to maxLength characters and follows the rule
     * of every name the stone shows, {@link NameRule}: something visible, no
     * unassigned, private-use or surrogate code point (a lone surrogate
     * included), nothing invisible (a control character such as NUL, a format
     * character such as the zero-width and bidi controls, a default-ignorable
     * character such as a variation selector, a line or paragraph separator, a
     * Hangul filler, a blank Braille pattern) but the parts of an emoji
     * sequence, no combining mark on nothing and no more than 4 on one character,
     * and no symbol which draws nothing or a box. An IDENTITY name (Circle, DataType) also has
     * no space but the plain space, never two in a row, never first or last; a LABEL (Data
     * Object) may have any space, which the stone writes as one plain space. Look-alike
     * letters of different scripts are not detected.
     *
     * @param errors    Map to add the error to
     * @param field     Key for the Error Map
     * @param value     The name, may be null
     * @param maxLength The maximum length of the normalised name
     * @param message   Message to add to Error Map if the name is empty or too long
     * @param kind      IDENTITY for a name which tells one thing from another (Circle, DataType), LABEL for the others (Data Object)
     */
    protected static void checkValidName(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message,
                                         final NameRule.Kind kind) {
        checkName(errors, field, value, maxLength, message, false, kind);
    }

    /**
     * As {@link #checkValidName(Map, String, String, int, String, NameRule.Kind)}, but for
     * a new name of something which exists: an empty one (nothing but white
     * space) is allowed, as it means that the name is not changed.
     *
     * @param errors    Map to add the error to
     * @param field     Key for the Error Map
     * @param value     The name, may be null
     * @param maxLength The maximum length of the normalised name
     * @param message   Message to add to Error Map if the name is too long
     * @param kind      IDENTITY or LABEL, see {@link #checkValidName(Map, String, String, int, String, NameRule.Kind)}
     */
    protected static void checkValidNewName(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message,
                                            final NameRule.Kind kind) {
        checkName(errors, field, value, maxLength, message, true, kind);
    }

    private static void checkName(final Map<String, String> errors, final String field, final String value, final int maxLength, final String message,
                                  final boolean blankMeansUnchanged, final NameRule.Kind kind) {
        if (value == null) {
            return;
        }
        // Normalising takes every space around the name, so a name of nothing but spaces is empty.
        final String name = normalisedName(value);
        if (blankMeansUnchanged && name.isEmpty()) {
            return;
        }
        if (name.isEmpty() || (name.length() > maxLength)) {
            errors.putIfAbsent(field, message);
        } else {
            String flaw = NameRule.flaw(name, kind);
            if ((flaw == null) && !fitsAfterFolding(name, kind)) {
                flaw = NameForms.TOO_LONG_FOLDED;
            }
            if (flaw != null) {
                errors.put(field, ((kind == NameRule.Kind.ACCOUNT) ? "The account name " : "The name ") + flaw + '.');
            }
        }
    }

    /** Whether the folded forms of a name, which are stored with it and are longer for some letters ({@code ß} is {@code ss}), fit their columns. */
    private static boolean fitsAfterFolding(final String name, final NameRule.Kind kind) {
        return (kind == NameRule.Kind.LABEL) ? NameForms.fitsLabelColumn(name) : NameForms.fitsAccountColumns(name);
    }

    /**
     * As {@link #checkValidName(Map, String, String, int, String, NameRule.Kind)}, for the
     * name of an account, which is how one Member knows another: it follows
     * the stricter rule of an account name, see {@link #isPlainAccountName(String)}.
     *
     * @param errors              Map to add the error to
     * @param field               Key for the Error Map
     * @param value               The name, may be null
     * @param message             Message to add to Error Map if the name is too long
     * @param blankMeansUnchanged Whether a name of nothing but white space means that the name is not changed
     */
    protected static void checkValidAccountName(final Map<String, String> errors, final String field, final String value, final String message,
                                                final boolean blankMeansUnchanged) {
        checkName(errors, field, value, Constants.MAX_NAME_LENGTH, message, blankMeansUnchanged, NameRule.Kind.ACCOUNT);
    }

    /**
     * Whether a name is a valid name of a new account: after
     * {@link #normalisedName(String)} it has 1 to
     * {@link Constants#MAX_NAME_LENGTH} characters and it is plain, see
     * {@link #isPlainAccountName(String)}.
     *
     * @param value The name as it was given, may be null
     * @return True if an account may be made with it
     */
    public static boolean isValidAccountName(final String value) {
        if (value == null) {
            return false;
        }
        final String name = normalisedName(value);

        return !name.isEmpty() && (name.length() <= Constants.MAX_NAME_LENGTH) && isPlainAccountName(name) && NameForms.fitsAccountColumns(name);
    }

    /**
     * Whether a normalised account name follows the rule of an account name
     * ({@link NameRule}, with the part of an account): besides the rule of
     * every name (something visible, no invisible character, no unassigned,
     * private-use or surrogate code point), the only space in it is the
     * plain space (U+0020), never two of them in a row (they show as one); and
     * a combining mark is non-spacing or spacing and follows a letter or
     * digit. Names which look alike are told apart by the skeleton of the name
     * ({@link NameForms#skeleton(String)}), when the account is made.
     *
     * @param name The name, normalised
     * @return True if it is plain
     */
    public static boolean isPlainAccountName(final String name) {
        return NameRule.flaw(name, NameRule.Kind.ACCOUNT) == null;
    }

    /**
     * A name as it is checked, compared and stored: with the white space
     * around it removed (every space character of Unicode, such as no-break
     * spaces, as well as what Java counts as white space), and in Unicode
     * normal form C, so the same name written with precomposed or combining
     * characters is one name. A text which is still longer than
     * {@link NameForms#MAX_RAW_LENGTH} once it is trimmed is too long for every
     * name, and is given back trimmed but not normalised.
     *
     * @param value The name, not null
     * @return The normalised name
     */
    public static String normalisedName(final String value) {
        int start = 0;
        int end = value.length();
        while ((start < end) && isSpace(value.codePointAt(start))) {
            start += Character.charCount(value.codePointAt(start));
        }
        while ((end > start) && isSpace(value.codePointBefore(end))) {
            end -= Character.charCount(value.codePointBefore(end));
        }

        return NameForms.normalForm(value.substring(start, end), Normalizer.Form.NFC);
    }

    private static boolean isSpace(final int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    /**
     * Checks an avatar, if given: the ID of a picture the clients know, made
     * of lowercase letters, digits and hyphens; empty to remove it.
     *
     * @param errors Map to add the error to
     * @param value  The avatar, may be null
     */
    protected static void checkValidAvatar(final Map<String, String> errors, final String value) {
        if ((value != null) && !Constants.AVATAR_PATTERN.matcher(value).matches()) {
            errors.put(Constants.FIELD_AVATAR, "The avatar must be at most " + Constants.MAX_AVATAR_LENGTH + " lowercase letters, digits or hyphens.");
        }
    }

    /**
     * Checks a Name Key, if given: Base64url without padding, at most
     * {@link Constants#MAX_NAME_KEY_LENGTH} characters.
     *
     * @param errors Map to add the error to
     * @param value  The Name Key, may be null
     */
    protected static void checkValidNameKey(final Map<String, String> errors, final String value) {
        if ((value != null) && !Constants.NAME_KEY_PATTERN.matcher(value).matches()) {
            errors.put(Constants.FIELD_NAME_KEY, "The Name Key must be 1 to " + Constants.MAX_NAME_KEY_LENGTH + " Base64url characters, without padding.");
        }
    }

    /**
     * <p>Checks if the given Id is valid, i.e., that it matches the standard
     * UUID regular expression. The method takes an error map which it will add
     * the given field to as a key with the message provided, if the id (value)
     * is invalid.</p>
     *
     * @param errors  Map to store the error information in if id is invalid
     * @param field   Name of the field from the request/dto holding the value
     * @param value   The value to check if is a valid ID (UUID)
     * @param message The error message to add to the error map
     * @see Constants#ID_PATTERN_REGEX
     */
    protected static void checkValidId(final Map<String, String> errors, final String field, final String value, final String message) {
        if ((value != null) && !Constants.ID_PATTERN.matcher(value).matches()) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks that the given value is neither null nor an invalid Id. The
     * method is a shorthand method invoking the
     * {@link #checkNotNull(Map, String, Object, String)} &amp;
     * {@link #checkValidId(Map, String, String, String)} methods.</p>
     *
     * @param errors  Error Map
     * @param field   Key for the Error Map
     * @param value   The value Object to check
     * @param message Message to add to Error Map if validation failed
     * @see #checkNotNull(Map, String, Object, String)
     * @see #checkValidId(Map, String, String, String)
     */
    protected static void checkNotNullAndValidId(final Map<String, String> errors, final String field, final String value, final String message) {
        checkNotNull(errors, field, value, message);
        checkValidId(errors, field, value, message);
    }

    /**
     * <p>Checks the given Integer value to ensure that it is valid, i.e.,
     * given and from 1 to the given max. If not, then the message
     * is added to the error map with the given field as key.</p>
     *
     * @param errors  Error Map
     * @param field   Key for the Error Map
     * @param value   The Integer to check
     * @param max     The maximum allowed value for the checked Integer
     * @param message Message to add to Error Map if validation failed
     */
    protected static void checkIntegerWithMax(final Map<String, String> errors, final String field, final Integer value, final int max, final String message) {
        if ((value == null) || (value < 1) || (value > max)) {
            errors.put(field, message);
        }
    }

    /**
     * <p>Checks if a URL is valid or not, it uses the URL methods to see if it
     * is valid, and if not - the given error map is extended with a fixed
     * message. The message of the Exception isn't used, as it repeats the
     * URL, which may hold a secret (the MasterKey's source), and the answer
     * is logged. The method is thus not logging or re-throwing the
     * exception, as the method is only intended as a pre-processing
     * check.</p>
     *
     * <p>The key for the error map, is the {@link Constants#FIELD_URL}, which
     * is the only EDS field holding a URL, and thus it is not a parameter to
     * this method, although it is for the other methods.</p>
     *
     * @param errors Map to store the error information in if URL is invalid
     * @param value  the URL to check
     * @see Constants#FIELD_URL
     */
    protected static void checkUrl(final Map<String, String> errors, final String value) {
        try {
            // The result is not used: the call only tests that the URL is valid.
            new URI(value).toURL();
        } catch (MalformedURLException | URISyntaxException | IllegalArgumentException _) {
            // Neither the Exception nor its message is passed on or
            // logged: it repeats the URL, which may hold a secret.
            errors.put(Constants.FIELD_URL, "The URL field is invalid.");
        }
    }

    /**
     * <p>Method added as per PMD rule InefficientEmptyStringCheck. It checks
     * the given value to see if it contains any non-whitespace characters. If
     * so, then it returns false - if the value has zero length or only
     * whitespace characters, then it returns true.</p>
     *
     * @param value Nullable value to check if is empty
     * @return True if the string is empty, meaning no non-whitespace chars exist
     */
    public static boolean isEmpty(final String value) {
        boolean whitespace = true;

        for (int i = 0; i < value.length(); i++) {
            if (!Character.isWhitespace(value.charAt(i))) {
                whitespace = false;
                break;
            }
        }

        return whitespace;
    }
}
