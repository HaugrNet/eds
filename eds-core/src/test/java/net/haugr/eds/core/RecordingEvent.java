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
package net.haugr.eds.core;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;
import java.lang.annotation.Annotation;
import java.util.List;
import java.util.concurrent.CompletionStage;
import net.haugr.eds.core.socket.DataChange;

/**
 * The event of the changes of the files of a Circle, for the tests without CDI: it keeps what is fired in the list it was given,
 * and does nothing else.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RecordingEvent implements Event<DataChange> {

    private static final String NOT_SUPPORTED = "The recording event only records what is fired.";

    private final List<DataChange> announced;

    /**
     * @param announced Where what is fired is kept
     */
    RecordingEvent(final List<DataChange> announced) {
        this.announced = announced;
    }

    @Override
    public void fire(final DataChange event) {
        announced.add(event);
    }

    @Override
    public <U extends DataChange> CompletionStage<U> fireAsync(final U event) {
        throw new UnsupportedOperationException(NOT_SUPPORTED);
    }

    @Override
    public <U extends DataChange> CompletionStage<U> fireAsync(final U event, final NotificationOptions options) {
        throw new UnsupportedOperationException(NOT_SUPPORTED);
    }

    @Override
    public Event<DataChange> select(final Annotation... qualifiers) {
        throw new UnsupportedOperationException(NOT_SUPPORTED);
    }

    @Override
    public <U extends DataChange> Event<U> select(final Class<U> subtype, final Annotation... qualifiers) {
        throw new UnsupportedOperationException(NOT_SUPPORTED);
    }

    @Override
    public <U extends DataChange> Event<U> select(final TypeLiteral<U> subtype, final Annotation... qualifiers) {
        throw new UnsupportedOperationException(NOT_SUPPORTED);
    }
}
