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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;

/**
 * Captures what a class logs at WARN and above (at DEBUG and above with
 * {@link #ofDebug}), for the tests which check
 * that a failure is logged. The logging of the tests is off otherwise, and
 * nothing captured goes on to the console. Only what the capturing thread
 * logs is kept. The tests of a JVM run one after another; two captures of
 * one logger at the same time are not supported.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final Level level;
    private final boolean additive;
    private final String thread = Thread.currentThread().getName();
    private final ListAppender<ILoggingEvent> appender = new SafeAppender();

    private LogCapture(final Class<?> type, final Level captured) {
        logger = (Logger) LoggerFactory.getLogger(type);
        level = logger.getLevel();
        additive = logger.isAdditive();
        appender.start();
        logger.addAppender(appender);
        logger.setAdditive(false);
        logger.setLevel(captured);
    }

    /**
     * Starts capturing what the given class logs at WARN and above.
     *
     * @param type The class whose logger is captured
     * @return The capture, to close when done
     */
    public static LogCapture of(final Class<?> type) {
        return new LogCapture(type, Level.INFO);
    }

    /**
     * Starts capturing what the given class logs at DEBUG and above, for the
     * tests which check what a line at DEBUG does not say.
     *
     * @param type The class whose logger is captured
     * @return The capture, to close when done
     */
    public static LogCapture ofDebug(final Class<?> type) {
        return new LogCapture(type, Level.DEBUG);
    }

    /**
     * The messages logged as DEBUG, formatted, each followed by the exception
     * which went with it as a log prints it (its text and its stack), if any.
     *
     * @return The messages, in order
     */
    public List<String> debugs() {
        return withStack(Level.DEBUG);
    }

    /**
     * The messages logged as INFO, formatted.
     *
     * @return The messages, in order
     */
    public List<String> infos() {
        return appender.list.stream()
                .filter(event -> (event.getLevel() == Level.INFO) && thread.equals(event.getThreadName()))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /**
     * The messages logged as WARN, formatted.
     *
     * @return The messages, in order
     */
    public List<String> warnings() {
        return appender.list.stream()
                .filter(event -> (event.getLevel() == Level.WARN) && thread.equals(event.getThreadName()))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /**
     * The messages logged as ERROR, formatted.
     *
     * @return The messages, in order
     */
    public List<String> errors() {
        return appender.list.stream()
                .filter(event -> (event.getLevel() == Level.ERROR) && thread.equals(event.getThreadName()))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /**
     * The messages logged as ERROR, formatted, each followed by the exception
     * which went with it as a log prints it (its text and its stack), if any.
     *
     * @return The messages, in order
     */
    public List<String> errorsWithStack() {
        return withStack(Level.ERROR);
    }

    private List<String> withStack(final Level wanted) {
        return appender.list.stream()
                .filter(event -> (event.getLevel() == wanted) && thread.equals(event.getThreadName()))
                .map(event -> (event.getThrowableProxy() == null)
                        ? event.getFormattedMessage()
                        : (event.getFormattedMessage() + System.lineSeparator() + ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .toList();
    }

    /**
     * The list of the appender is read by the test while the threads of the code under test (the virtual threads of
     * the socket hub, say) append to it, which a plain ArrayList does not allow (ConcurrentModificationException).
     */
    private static final class SafeAppender extends ListAppender<ILoggingEvent> {

        private SafeAppender() {
            list = new CopyOnWriteArrayList<>();
        }
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(level);
        logger.setAdditive(additive);
        appender.stop();
    }
}
