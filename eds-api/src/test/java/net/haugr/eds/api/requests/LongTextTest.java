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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import jakarta.json.bind.annotation.JsonbProperty;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.dtos.TrusteeSecret;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.junit.jupiter.api.Test;

/**
 * <p>A long text in a field of a request costs its length once, not its length for each of its characters. The JDK puts a
 * text in lower or upper case by growing the result with a copy of all of it for each character which becomes longer, as
 * U+0130 does: 80,000 of them took 2.6 s, and a body may have millions, before anybody has logged in.</p>
 *
 * <p>The work is counted by the memory which the thread takes, not by time: a copy for each of the {@value #LENGTH}
 * characters would take more than 50 MB.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LongTextTest {

    private static final int LENGTH = 5_000;
    private static final String LONG = "\u0130".repeat(LENGTH);
    private static final long MOST_BYTES = 2_000_000;
    private static final Path SOURCES = Path.of("src", "main", "java");
    // On a text: the methods of Character take one character.
    private static final Pattern CASE = Pattern.compile("(?<!Character)\\.to(?:Lower|Upper)Case\\(");
    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    @Test
    void testNoFieldOfARequestCostsMoreForEachCharacter() throws Exception {
        final List<String> expensive = new ArrayList<>();
        for (final Method setter : setters()) {
            for (final Object request : requests(setter.getDeclaringClass())) {
                final long before = THREADS.getCurrentThreadAllocatedBytes();
                setter.invoke(request, LONG);
                errors(request);
                final long bytes = THREADS.getCurrentThreadAllocatedBytes() - before;
                if (bytes > MOST_BYTES) {
                    expensive.add(setter.getDeclaringClass().getSimpleName() + '.' + setter.getName() + ": " + bytes);
                }
            }
        }
        assertEquals(List.of(), expensive);
    }

    /**
     * Each field for an ID is found by its schema. Two have no check in their request, as the core looks the ID up once the Member is
     * logged in: the one an entry is about, and the first administrator of a new Circle.
     */
    @Test
    void testALongTextIsRefusedAsAnIdOfEachRequest() throws Exception {
        final List<String> accepted = new ArrayList<>();
        int ids = 0;
        for (final Method setter : setters()) {
            final Class<?> type = setter.getDeclaringClass();
            final String name = setter.getName();
            final Field field = field(type, Character.toLowerCase(name.charAt(3)) + name.substring(4));
            if (AbstractRequest.class.isAssignableFrom(type) && isId(field)) {
                ids++;
                boolean refused = false;
                for (final Object request : requests(type)) {
                    setter.invoke(request, LONG);
                    refused |= errors(request).containsKey(field.getAnnotation(JsonbProperty.class).value());
                }
                if (!refused) {
                    accepted.add(type.getSimpleName() + '.' + name);
                }
            }
        }
        assertEquals(List.of("ProcessCircleRequest.setMemberId"), accepted);
        assertTrue(ids > 15, "The fields for an ID were found: " + ids);
    }

    @Test
    void testALongTextIsRefusedAsTheMemberOfASecret() {
        final ProcessTrusteeRequest request = new ProcessTrusteeRequest();
        request.setAction(Action.SECRETS);
        final TrusteeSecret set = new TrusteeSecret();
        final long before = THREADS.getCurrentThreadAllocatedBytes();
        set.setMemberId(LONG);
        set.setSecret("secret");
        request.setSecrets(List.of(set, new TrusteeSecret("a" + LONG, "secret")));

        assertEquals("Every secret needs a valid Member Id.", request.validate().get(Constants.FIELD_SECRETS));
        assertTrue((THREADS.getCurrentThreadAllocatedBytes() - before) < MOST_BYTES, "A copy for each character");
    }

    /** What a client sent is put in lower case in one place, which looks at its length first; names are folded character by character. */
    @Test
    void testATextIsPutInLowerOrUpperCaseInTwoPlacesOnly() throws IOException {
        final List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (final Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                Files.readAllLines(file).stream().filter(line -> CASE.matcher(line).find()).forEach(line -> found.add(file.getFileName() + ": " + line.strip()));
            }
        }
        assertEquals(List.of(
                "Constants.java: return ((id == null) || (id.length() > ID_LENGTH)) ? id : id.toLowerCase(java.util.Locale.ROOT);",
                "NameForms.java: new String(Character.toChars(lower)).toUpperCase(Locale.ROOT).codePoints().forEach(upper -> out.appendCodePoint(Character.toLowerCase(upper)));"),
                found, "A text of a client in lower or upper case: only an ID (Constants.lowerId), or one character at a time");
    }

    // The methods which set a text of what a client sends, of all requests.
    private static List<Method> setters() throws IOException, ClassNotFoundException {
        final List<Method> setters = new ArrayList<>();
        final String packageName = LongTextTest.class.getPackageName();
        try (Stream<Path> files = Files.list(SOURCES.resolve(packageName.replace('.', '/')))) {
            for (final Path file : files.filter(path -> !path.endsWith("package-info.java")).sorted().toList()) {
                final Class<?> type = Class.forName(packageName + '.' + file.getFileName().toString().replace(".java", ""));
                if (!Modifier.isAbstract(type.getModifiers())) {
                    Arrays.stream(type.getDeclaredMethods())
                            .filter(method -> method.getName().startsWith("set") && Modifier.isPublic(method.getModifiers()))
                            .filter(method -> Arrays.equals(method.getParameterTypes(), new Class<?>[] { String.class }))
                            .forEach(setters::add);
                }
            }
        }
        return setters;
    }

    // One request for each action, or one if there are none.
    private static Collection<Object> requests(final Class<?> type) throws ReflectiveOperationException {
        final List<Object> requests = new ArrayList<>();
        if (ActionRequest.class.isAssignableFrom(type)) {
            for (final Action action : Action.values()) {
                final ActionRequest request = (ActionRequest) type.getDeclaredConstructor().newInstance();
                request.setAction(action);
                requests.add(request);
            }
        } else {
            requests.add(type.getDeclaredConstructor().newInstance());
        }
        return requests;
    }

    private static Map<String, String> errors(final Object request) {
        return (request instanceof AbstractRequest checked) ? checked.validate() : Map.of();
    }

    private static boolean isId(final Field field) {
        final Schema schema = (field == null) ? null : field.getAnnotation(Schema.class);
        return (schema != null) && Constants.ID_PATTERN_REGEX.equals(schema.pattern());
    }

    private static Field field(final Class<?> type, final String name) {
        return Arrays.stream(type.getDeclaredFields()).filter(field -> field.getName().equals(name)).findFirst().orElse(null);
    }
}
