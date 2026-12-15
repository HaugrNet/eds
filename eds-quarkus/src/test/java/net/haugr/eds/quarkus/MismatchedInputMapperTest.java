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

import io.quarkus.hibernate.validator.runtime.jaxrs.ResteasyReactiveViolationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import jakarta.validation.ValidationException;
import jakarta.ws.rs.core.Response;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import org.junit.jupiter.api.Test;

/**
 * <p>A violation of a constraint of an endpoint is the client's fault (400);
 * any other violation, and a validation failure which is no violation, is a
 * failure of the stone: 500 with a reference, and logged with its cause.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MismatchedInputMapperTest {

    private static final String SECRET = "secret-value-of-the-client";

    /** Held, as a logger which nothing refers to may be collected and lose its handler. */
    private final MismatchedInputMapper mapper = new MismatchedInputMapper();

    private static final Logger COMMON_LOGGER = Logger.getLogger("net.haugr.eds.core.services.CommonService");

    @Test
    void testAViolationOfAnEndpointIsTheClientsFault() {
        try (Response response = mapper.toResponse(new ResteasyReactiveViolationException(Set.of(violation(ElementKind.PARAMETER))))) {
            assertEquals(400, response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), answer.getReturnCode());
            assertEquals(MismatchedInputMapper.MESSAGE_CONSTRAINT, answer.getReturnMessage());
        }
    }

    @Test
    void testAReturnValueOrAnInternalViolationIsAFailureOfTheStone() {
        final List<String> logged = new ArrayList<>();
        final Handler handler = collecting(logged);
        COMMON_LOGGER.addHandler(handler);
        try {
            assertFailure(mapper.toResponse(new ResteasyReactiveViolationException(Set.of(violation(ElementKind.RETURN_VALUE)))));
            assertFailure(mapper.toResponse(new ConstraintViolationException(Set.of(violation(ElementKind.PARAMETER)))));
            assertFailure(mapper.toResponse(new ValidationException(SECRET)));
        } finally {
            COMMON_LOGGER.removeHandler(handler);
        }
        assertEquals(3, logged.size(), logged.toString());
        assertTrue(logged.stream().allMatch(line -> line.startsWith("ERROR")), logged.toString());
    }

    private static void assertFailure(final Response response) {
        try (response) {
            assertEquals(500, response.getStatus());
            final EDSResponse answer = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.ERROR.getCode(), answer.getReturnCode());
            assertTrue(answer.getReturnMessage().contains("reference"), answer.getReturnMessage());
            assertFalse(answer.getReturnMessage().contains(SECRET), answer.getReturnMessage());
        }
    }

    private static Handler collecting(final List<String> messages) {
        return new Handler() {
            @Override
            public void publish(final LogRecord entry) {
                messages.add((entry.getLevel() == Level.SEVERE ? "ERROR" : entry.getLevel().toString()) + " " + entry.getMessage());
            }

            @Override
            public void flush() {
                // Nothing is buffered.
            }

            @Override
            public void close() {
                // Nothing is held.
            }
        };
    }

    private static ConstraintViolation<?> violation(final ElementKind kind) {
        final Path.Node node = proxy(Path.Node.class, "getKind", kind);
        final Path path = proxy(Path.class, "iterator", List.of(node).iterator());

        return proxy(ConstraintViolation.class, "getPropertyPath", path);
    }

    private static <T> T proxy(final Class<T> type, final String method, final Object answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, called, args) -> {
            return switch (called.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> type.getSimpleName();
                default -> method.equals(called.getName()) ? answer : null;
            };
        }));
    }
}
