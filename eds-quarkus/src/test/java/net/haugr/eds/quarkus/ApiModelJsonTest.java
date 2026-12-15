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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.json.bind.annotation.JsonbNillable;
import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbTypeAdapter;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import net.haugr.eds.api.common.ByteArrayAdapter;
import net.haugr.eds.api.dtos.Entry;
import net.haugr.eds.api.responses.EDSResponse;
import org.junit.jupiter.api.Test;

/**
 * <p>The models of {@code eds-api} carry JSON-B annotations, but the stone's object mapper is Jackson, which
 * ignores them. A client on plain JSON-B and the stone must still agree on the wire, so this test reads the
 * annotations and holds the real mapper of the stone (the one the REST layer uses) to them. The models are
 * every class of the API with a JSON-B annotation, found by scanning it, so a new model is covered at once.
 * Every annotated field is written under the name of its {@code JsonbProperty}, with no other name beside; a
 * {@code byte[]} which the model gives the Base64 adapter is the Base64 text; a time is the text of
 * {@code ISO_LOCAL_DATE_TIME}; and what the mapper wrote reads back into the same model, for the requests and
 * the parts, which are what the stone reads (a response, which the stone only writes, keeps the write checks:
 * its setter of the return code takes the enum, the wire holds the number). {@code JsonbNillable} is pinned
 * only as far as a null field of a new model is written as a null; whether a model with a value in the
 * field does the same is no part of it, nor is the order of the properties.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class ApiModelJsonTest {

    /** Every class of the API which carries a JSON-B annotation, found by scanning the API. */
    private static final List<Class<?>> MODELS = scanModels();

    @Inject
    ObjectMapper mapper;

    @Test
    void testEveryAnnotatedFieldIsWrittenUnderItsNameAndNoOtherName() throws IOException {
        for (final Class<?> model : MODELS) {
            final JsonNode tree = mapper.readTree(mapper.writeValueAsString(filled(model, 0)));
            final Set<String> expected = new HashSet<>();
            for (final Field field : annotated(model)) {
                final String name = nameOf(field);
                expected.add(name);
                assertTrue(tree.has(name), model.getSimpleName() + "." + name);
            }
            if (EDSResponse.class.isAssignableFrom(model)) {
                expected.add("ok"); // the public getter isOk() is a property in JSON-B too
            }
            final Set<String> written = new HashSet<>();
            tree.fieldNames().forEachRemaining(written::add);
            assertEquals(expected, written, model.getSimpleName());
        }
    }

    @Test
    void testABinaryFieldIsTheBase64TextOfItsAdapterAndATimeIsIsoText() throws IOException {
        for (final Class<?> model : MODELS) {
            final Object filled = filled(model, 0);
            final JsonNode tree = mapper.readTree(mapper.writeValueAsString(filled));
            for (final Field field : annotated(model)) {
                final JsonNode node = tree.get(nameOf(field));
                if (field.isAnnotationPresent(JsonbTypeAdapter.class)) {
                    assertEquals(JsonbTypeAdapter.class.cast(field.getAnnotation(JsonbTypeAdapter.class)).value(), ByteArrayAdapter.class);
                    assertEquals(new ByteArrayAdapter().adaptToJson((byte[]) read(field, filled)), node.asText(), field.getName());
                    assertTrue(node.isTextual(), field.getName());
                } else if (field.getType() == LocalDateTime.class) {
                    assertEquals(DateTimeFormatter.ISO_LOCAL_DATE_TIME.format((LocalDateTime) read(field, filled)), node.asText(), field.getName());
                    assertTrue(node.isTextual(), field.getName());
                }
            }
        }
    }

    @Test
    void testANillableNullIsWrittenAsNull() throws ReflectiveOperationException, IOException {
        for (final Class<?> model : MODELS) {
            final Object empty = model.getDeclaredConstructor().newInstance();
            final JsonNode tree = mapper.readTree(mapper.writeValueAsString(empty));
            for (final Field field : annotated(model)) {
                if (field.isAnnotationPresent(JsonbNillable.class) && (read(field, empty) == null)) {
                    assertTrue(tree.has(nameOf(field)) && tree.get(nameOf(field)).isNull(), model.getSimpleName() + "." + nameOf(field));
                }
            }
        }
    }

    @Test
    void testWhatTheMapperWroteReadsBackIntoTheSameModel() throws IOException {
        for (final Class<?> model : MODELS) {
            if (EDSResponse.class.isAssignableFrom(model)) {
                continue; // the stone only writes a response (its setReturnCode takes the enum, the wire holds the number)
            }
            final String written = mapper.writeValueAsString(filled(model, 0));
            assertEquals(mapper.readTree(written), mapper.readTree(mapper.writeValueAsString(mapper.readValue(written, model))), model.getSimpleName());
        }
    }

    private static List<Class<?>> scanModels() {
        try {
            final Path root = Path.of(Entry.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            final List<String> names = new ArrayList<>();
            if (Files.isDirectory(root)) {
                try (Stream<Path> files = Files.walk(root)) {
                    files.map(root::relativize).map(path -> path.toString().replace(File.separatorChar, '/')).forEach(names::add);
                }
            } else {
                try (JarFile jar = new JarFile(root.toFile())) {
                    jar.stream().map(JarEntry::getName).forEach(names::add);
                }
            }
            final List<Class<?>> models = new ArrayList<>();
            for (final String name : names) {
                addModel(models, name);
            }
            models.sort(Comparator.comparing(Class::getName));
            return models;
        } catch (IOException | URISyntaxException | ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void addModel(final List<Class<?>> models, final String file) throws ClassNotFoundException {
        if (file.startsWith("net/haugr/eds/api/") && file.endsWith(".class") && !file.contains("$") && !file.endsWith("package-info.class")) {
            final Class<?> type = Class.forName(file.substring(0, file.length() - ".class".length()).replace('/', '.'));
            if (!Modifier.isAbstract(type.getModifiers()) && carriesJsonb(type)) {
                models.add(type);
            }
        }
    }

    private static boolean carriesJsonb(final Class<?> type) {
        final List<AnnotatedElement> elements = new ArrayList<>(List.of(type));
        elements.addAll(List.of(type.getDeclaredFields()));
        elements.addAll(List.of(type.getDeclaredMethods()));
        return elements.stream().flatMap(element -> Stream.of(element.getAnnotations()))
                .anyMatch(annotation -> "jakarta.json.bind.annotation".equals(annotation.annotationType().getPackageName()));
    }

    @Test
    void testTheScanFindsTheModels() {
        final Set<String> found = new HashSet<>();
        MODELS.forEach(model -> found.add(model.getSimpleName()));
        for (final String name : List.of("CircleRotation", "Metadata", "Sanity", "SanityRequest", "StatusKeyRequest", "StatusKeyResponse",
                "CircleFeature", "CircleFeatureRequest", "CircleFeatureResponse", "DataType", "SocketFrame", "StatusSeries", "TrusteeSecret",
                "EntryRequest", "EntryResponse", "Entry", "Member", "Circle", "Trustee", "StatusSample", "Authentication")) {
            assertTrue(found.contains(name), name);
        }
    }

    private static List<Field> annotated(final Class<?> model) {
        final List<Field> fields = new ArrayList<>();
        for (Class<?> type = model; (type != null) && (type != Object.class); type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(JsonbProperty.class)) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    /** The private fields are read and written through a lookup on their class, which needs no change of their access. */
    private static VarHandle handle(final Field field) {
        try {
            return MethodHandles.privateLookupIn(field.getDeclaringClass(), MethodHandles.lookup()).unreflectVarHandle(field);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(field.toString(), e);
        }
    }

    private static Object read(final Field field, final Object target) {
        return (Object) handle(field).get(target);
    }

    private static void write(final Field field, final Object target, final Object value) {
        handle(field).set(target, value);
    }

    private static String nameOf(final Field field) {
        return field.getAnnotation(JsonbProperty.class).value();
    }

    private static Object filled(final Class<?> type, final int depth) {
        try {
            final Object model = type.getDeclaredConstructor().newInstance();
            for (final Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !"returnCode".equals(field.getName())) {
                    final Object value = value(field.getGenericType(), depth);
                    if (value != null) {
                        if (Modifier.isFinal(field.getModifiers())) {
                            fillFinal(read(field, model), value);
                        } else {
                            write(field, model, value);
                        }
                    }
                }
            }
            return superFilled(type, model, depth);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(type.getName(), e);
        }
    }

    private static Object superFilled(final Class<?> type, final Object model, final int depth) throws ReflectiveOperationException {
        for (Class<?> parent = type.getSuperclass(); (parent != null) && (parent != Object.class); parent = parent.getSuperclass()) {
            for (final Field field : parent.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers()) && !"returnCode".equals(field.getName())) {
                    final Object value = value(field.getGenericType(), depth);
                    if (value != null) {
                        write(field, model, value);
                    }
                }
            }
        }
        return model;
    }

    private static void fillFinal(final Object target, final Object value) throws ReflectiveOperationException {
        if (target instanceof List<?>) {
            target.getClass().getMethod("addAll", Collection.class).invoke(target, value);
        } else if (target instanceof Map<?, ?>) {
            target.getClass().getMethod("putAll", Map.class).invoke(target, value);
        }
    }

    private static Object value(final Type type, final int depth) throws ReflectiveOperationException {
        if (type instanceof Class<?> clazz) {
            return simple(clazz, depth);
        }
        if ((type instanceof ParameterizedType parameterized) && (parameterized.getRawType() instanceof Class<?> raw)) {
            if (List.class.isAssignableFrom(raw)) {
                final List<Object> list = new ArrayList<>();
                final Object element = (depth < 2) ? value(parameterized.getActualTypeArguments()[0], depth + 1) : null;
                if (element != null) {
                    list.add(element);
                }
                return list;
            }
            if (Map.class.isAssignableFrom(raw)) {
                final Map<String, Object> map = new HashMap<>();
                final Object element = value(parameterized.getActualTypeArguments()[1], depth + 1);
                if (element != null) {
                    map.put("key", element);
                }
                return map;
            }
        }
        return null;
    }

    private static Object simple(final Class<?> clazz, final int depth) {
        if (clazz == String.class) {
            return "text";
        } else if (clazz == byte[].class) {
            return new byte[] { 1, 2, 3, 4, 5 };
        } else if ((clazz == Long.class) || (clazz == long.class)) {
            return 12L;
        } else if ((clazz == Integer.class) || (clazz == int.class)) {
            return 7;
        } else if ((clazz == Boolean.class) || (clazz == boolean.class)) {
            return Boolean.TRUE;
        } else if (clazz == Double.class) {
            return 1.5d;
        } else if (clazz == LocalDateTime.class) {
            return LocalDateTime.of(2026, 12, 15, 10, 30, 15);
        } else if (clazz.isEnum()) {
            return clazz.getEnumConstants()[0];
        } else if (clazz.getName().startsWith("net.haugr.eds.api.") && (depth < 2)) {
            return filled(clazz, depth + 1);
        }
        return null;
    }
}
