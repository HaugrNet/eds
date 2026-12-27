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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.vertx.core.http.HttpMethod;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.services.BodyCounter;
import net.haugr.eds.core.services.DataService;
import org.junit.jupiter.api.Test;

/**
 * <p>The table of the size classes ({@link BodyLimit}) against the resources of
 * the API: every operation which can carry a body has an entry, so one which
 * is added without one fails here, and not by being limited to 64 KiB in the
 * field.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyClassTableTest {

    private static final String API = Constants.REST_API;
    private static final String SERVICES = "net/haugr/eds/core/services/";
    private static final String UPLOAD = "/data/{dataId}/content";
    // An id as the clients write it, with hyphens.
    private static final String ID = "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f";
    private static final Pattern PARAMETER = Pattern.compile("\\{([^}]+)}");

    private record Operation(HttpMethod method, String path, String where) {
    }

    @Test
    void testEveryOperationWhichCarriesABodyIsInTheTable() throws IOException, ClassNotFoundException {
        final List<Operation> operations = operations();
        // The API has more than fifty of them; a scan which finds none or a few has missed the resources.
        assertTrue(operations.size() > 50, "Found " + operations.size());
        for (final Operation operation : operations) {
            if ((operation.method == HttpMethod.POST) || (operation.method == HttpMethod.PUT)) {
                final String path = API + operation.path.replaceAll("\\{[^}]+}", "x1");
                if (!operation.path.equals(UPLOAD)) {
                    assertNotNull(BodyLimit.listed(operation.method, path), operation.where + " is not in the table of BodyLimit");
                }
            }
        }
    }

    @Test
    void testTheOperationsWhichCarryNoBodyAreNotInTheTableAndHaveTheSmallestClass() throws IOException, ClassNotFoundException {
        for (final Operation operation : operations()) {
            if ((operation.method == HttpMethod.GET) || (operation.method == HttpMethod.DELETE)) {
                final String path = API + operation.path.replaceAll("\\{[^}]+}", "x1");
                assertNull(BodyLimit.listed(operation.method, path), operation.where);
                assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(operation.method, path), operation.where);
            }
        }
    }

    @Test
    void testTheClassOfEachOperation() throws IOException, ClassNotFoundException {
        for (final Operation operation : operations()) {
            if (((operation.method == HttpMethod.POST) || (operation.method == HttpMethod.PUT)) && !operation.path.equals(UPLOAD)) {
                final String path = API + operation.path.replaceAll("\\{[^}]+}", "x1");
                assertEquals(expected(operation), BodyLimit.classOf(operation.method, path), operation.where + ' ' + path);
            }
        }
    }

    private static BodyClass expected(final Operation operation) {
        final String path = operation.path;
        if (operation.method == HttpMethod.POST) {
            if (List.of("/members/login", "/members/logout", "/authenticated", "/version", "/masterKey").contains(path)) {
                return BodyClass.PRE_AUTH;
            }
            if (List.of("/data/addData", "/data/updateData", "/data", "/trustees/setSecrets").contains(path)
                    || path.endsWith("/entries")) {
                return BodyClass.LARGE;
            }
        } else if (path.equals("/data/{dataId}") || path.endsWith("/secrets") || path.endsWith("/entries/{entryId}")) {
            return BodyClass.LARGE;
        } else if (path.equals("/data/{dataId}/thumbnail")) {
            return BodyClass.THUMBNAIL;
        }
        return BodyClass.JSON;
    }

    @Test
    void testTheNamesOfThePathsAreInTwoPlacesAndEveryRouteIsPlain() throws IOException, ClassNotFoundException {
        // The filter lets a name (any text, escaped) through in two places only. Every route of the API, with its
        // parameters as ids, is plain; and an escaped name is let through in the place of exactly these two parameters.
        final List<String> named = new ArrayList<>();
        for (final Operation operation : operations()) {
            final List<String> parameters = new ArrayList<>();
            final Matcher matcher = PARAMETER.matcher(operation.path);
            while (matcher.find()) {
                parameters.add(matcher.group(1));
            }
            assertNull(PlainPathTest.of(API + operation.path.replaceAll("\\{[^}]+}", ID)), operation.where);
            for (final String parameter : parameters) {
                final String withName = API + operation.path.replace("{" + parameter + "}", "a%20b").replaceAll("\\{[^}]+}", ID);
                final boolean letThrough = PlainPathTest.of(withName) == null;
                assertEquals(List.of("typeName", "label").contains(parameter), letThrough, operation.where + " " + parameter + ' ' + withName);
                if (letThrough) {
                    named.add(operation.path);
                }
            }
        }
        assertEquals(List.of("/dataTypes/{typeName}", "/status/keys/{label}"), named.stream().distinct().sorted().toList());
    }

    @Test
    void testTheLimitsOfTheClasses() {
        final Settings settings = Settings.getInstance();
        assertEquals(64L * 1024, BodyClass.PRE_AUTH.limit(settings));
        assertEquals(1024L * 1024, BodyClass.JSON.limit(settings));
        assertEquals(Constants.MAX_THUMBNAIL_SIZE, BodyClass.THUMBNAIL.limit(settings));
        assertEquals(BodyCounter.limit(settings), BodyClass.LARGE.limit(settings));
        assertEquals(BodyPool.JSON, BodyClass.THUMBNAIL.pool());
        assertEquals(BodyPool.PRE_AUTH, BodyClass.PRE_AUTH.pool());
        assertEquals(BodyPool.LARGE, BodyClass.LARGE.pool());
        // The pre-AUTH pool can't be filled through the JSON class: they are different pools.
        assertNotEquals(BodyClass.JSON.pool(), BodyClass.PRE_AUTH.pool());
    }

    @Test
    void testAnythingTheTableDoesNotNameHasTheSmallestClass() {
        for (final HttpMethod method : new HttpMethod[] { HttpMethod.GET, HttpMethod.HEAD, HttpMethod.DELETE, HttpMethod.OPTIONS, HttpMethod.PATCH,
                HttpMethod.POST, HttpMethod.PUT }) {
            assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(method, "/nothing/here"), method.name());
            assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(method, null), method.name());
        }
        // A method which the entry does not name: the thumbnail is PUT only, addData POST only, login POST only.
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.POST, API + "/data/x1/thumbnail"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.PUT, API + "/data/addData2/thumbnail/more"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.GET, API + "/data/addData"));
        // PUT /members/login is the update of the Member "login": the endpoint, so the class, of any other Member.
        assertEquals(BodyClass.JSON, BodyLimit.classOf(HttpMethod.PUT, API + "/members/login"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.GET, API + "/members/login"));
    }

    @Test
    void testPathTricksNeverGiveARequestALargerClassThanItsEndpoint() {
        final String id = UUID.randomUUID().toString();
        // What is told by the normalized path, which is what the request is routed by: a path which the table
        // does not name exactly is the smallest class, and the one trailing slash is the same path.
        assertEquals(BodyClass.LARGE, BodyLimit.classOf(HttpMethod.POST, API + "/data/addData/"));
        assertEquals(BodyClass.LARGE, BodyLimit.classOf(HttpMethod.PUT, API + "/data/" + id + "/"));
        assertEquals(BodyClass.THUMBNAIL, BodyLimit.classOf(HttpMethod.PUT, API + "/data/" + id + "/thumbnail/"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.POST, API + "/members/login/"));
        final String[] tricks = { "//api/v1/members/login", "/api/v1//members/login", "/api/v1/members/login//", "/api/v1/members/login;x=1",
                "/api/v1/members%2Flogin", "/API/V1/MEMBERS/LOGIN", "/api/v1/members/./login", "/api/v1/members/%2e/login",
                "/api/v1/members/login/x" };
        for (final String trick : tricks) {
            assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.POST, trick), trick);
        }
        for (final String trick : new String[] { "//api/v1/data/addData", "/api/v1/data//addData", "/api/v1/data/addData;x=1", "/api/v1/data%2FaddData",
                "/API/V1/DATA/ADDDATA", "/api/v1/data/addData//", "/api/v1/data/addData/x" }) {
            assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.POST, trick), trick);
        }
        // A segment with a matrix parameter or an escaped slash is still one segment, as the router has it: the
        // endpoint is the same, so is the class; two segments, or another case, name no endpoint.
        assertEquals(BodyClass.THUMBNAIL, BodyLimit.classOf(HttpMethod.PUT, "/api/v1/data/" + id + ";x=1/thumbnail"));
        assertEquals(BodyClass.LARGE, BodyLimit.classOf(HttpMethod.PUT, "/api/v1/data/" + id + "%2Fthumbnail"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.PUT, "/api/v1/data/" + id + "/THUMBNAIL"));
        assertEquals(BodyClass.PRE_AUTH, BodyLimit.classOf(HttpMethod.PUT, "/api/v1/data/" + id + "/thumbnail/more"));
    }

    @Test
    void testTheMessageOfEachClass() {
        assertTrue(BodyLimit.tooLargeMessage(BodyClass.LARGE, 99).contains("PUT /data/{dataId}/content"));
        assertFalse(BodyLimit.tooLargeMessage(BodyClass.JSON, 99).contains("PUT"));
        assertFalse(BodyLimit.tooLargeMessage(BodyClass.PRE_AUTH, 99).contains("PUT"));
        assertTrue(BodyLimit.tooLargeMessage(BodyClass.THUMBNAIL, 99).contains("thumbnail"));
        for (final BodyClass bodyClass : BodyClass.values()) {
            assertTrue(BodyLimit.tooLargeMessage(bodyClass, 99).contains("99 bytes"), bodyClass.name());
        }
    }

    // The resources of the API: every class of the services package which has a path, and what it has.
    private static List<Operation> operations() throws IOException, ClassNotFoundException {
        final List<Operation> operations = new ArrayList<>();
        for (final Class<?> resource : resources()) {
            final String base = resource.getAnnotation(Path.class).value();
            for (final Method method : resource.getDeclaredMethods()) {
                final HttpMethod verb = verbOf(method);
                if (verb != null) {
                    final Path own = method.getAnnotation(Path.class);
                    final String path = join(base, (own != null) ? own.value() : "");
                    operations.add(new Operation(verb, path, resource.getSimpleName() + '.' + method.getName() + ' ' + verb + ' ' + path));
                }
            }
        }
        return operations;
    }

    /** Every operation of the API, as the class and the method which answer it. */
    static List<String> operationNames() throws IOException, ClassNotFoundException {
        return operations().stream().map(operation -> operation.where.substring(0, operation.where.indexOf(' '))).toList();
    }

    private static HttpMethod verbOf(final Method method) {
        if (method.isAnnotationPresent(POST.class)) {
            return HttpMethod.POST;
        } else if (method.isAnnotationPresent(PUT.class)) {
            return HttpMethod.PUT;
        } else if (method.isAnnotationPresent(GET.class)) {
            return HttpMethod.GET;
        } else if (method.isAnnotationPresent(DELETE.class)) {
            return HttpMethod.DELETE;
        }
        return null;
    }

    private static String join(final String base, final String path) {
        final String joined = (base.startsWith("/") ? base : '/' + base) + (path.isEmpty() ? "" : (path.startsWith("/") ? path : '/' + path));
        return joined.endsWith("/") && (joined.length() > 1) ? joined.substring(0, joined.length() - 1) : joined;
    }

    private static List<Class<?>> resources() throws IOException, ClassNotFoundException {
        final List<Class<?>> resources = new ArrayList<>();
        for (final String name : classNames()) {
            if (name.endsWith(".class") && !name.contains("$")) {
                final Class<?> candidate = Class.forName(SERVICES.replace('/', '.') + name.substring(0, name.length() - ".class".length()));
                if (candidate.isAnnotationPresent(Path.class)) {
                    resources.add(candidate);
                }
            }
        }
        return resources;
    }

    // The entries of the services package, where the classes are: a directory lists its names, a JAR its entries.
    private static List<String> classNames() throws IOException {
        final List<String> names = new ArrayList<>();
        final Enumeration<URL> locations = DataService.class.getClassLoader().getResources(SERVICES);
        while (locations.hasMoreElements()) {
            final URL location = locations.nextElement();
            if (location.openConnection() instanceof JarURLConnection connection) {
                final Enumeration<JarEntry> entries = connection.getJarFile().entries();
                while (entries.hasMoreElements()) {
                    final String name = entries.nextElement().getName();
                    if (name.startsWith(SERVICES) && (name.indexOf('/', SERVICES.length()) < 0)) {
                        names.add(name.substring(SERVICES.length()));
                    }
                }
            } else {
                try (BufferedReader listing = new BufferedReader(new InputStreamReader(location.openStream(), StandardCharsets.UTF_8))) {
                    for (String line = listing.readLine(); line != null; line = listing.readLine()) {
                        names.add(line);
                    }
                }
            }
        }
        return names;
    }
}
