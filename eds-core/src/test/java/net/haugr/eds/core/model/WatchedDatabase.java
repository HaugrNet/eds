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
package net.haugr.eds.core.model;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;

/**
 * A database whose connections note how their transactions begin and end, and
 * which can be made to fail at a point of a test's choice: after a statement
 * was run (of those from {@code createStatement}), in place of a commit, or in
 * place of a rollback.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class WatchedDatabase {

    static final String BEGIN = "setAutoCommit(false)";
    static final String END = "setAutoCommit(true)";
    static final String COMMIT = "commit";
    static final String ROLLBACK = "rollback";

    /** What a test does between two statements. */
    @FunctionalInterface
    interface Work {
        void run() throws Throwable;
    }

    private final DataSource database;
    private final List<String> events = new CopyOnWriteArrayList<>();
    // What is done after the statement of a number, from 1, was run; and what fails in place of a commit or a rollback.
    private int watchedNumber = 0;
    private Work afterStatement = () -> { };
    private Work beforeBegin = () -> { };
    private Throwable atCommit = null;
    private Throwable atRollback = null;
    private int statements = 0;

    WatchedDatabase(final DataSource database) {
        this.database = database;
    }

    /** Fails with the given failure after the statement of the given number was run. */
    WatchedDatabase failingAfter(final int number, final Throwable failure) {
        return after(number, () -> {
            throw failure;
        });
    }

    /** Runs the work after the statement of the given number was run. */
    WatchedDatabase after(final int number, final Work work) {
        watchedNumber = number;
        afterStatement = work;
        return this;
    }

    /** Runs the work before the first transaction begins. */
    WatchedDatabase atBegin(final Work work) {
        beforeBegin = work;
        return this;
    }

    /** Fails with the given failure in place of each commit. */
    WatchedDatabase failingAtCommit(final Throwable failure) {
        atCommit = failure;
        return this;
    }

    /** Fails with the given failure in place of each rollback. */
    WatchedDatabase failingAtRollback(final Throwable failure) {
        atRollback = failure;
        return this;
    }

    /** What was called on the connections, in order. */
    List<String> events() {
        return List.copyOf(events);
    }

    DataSource dataSource() {
        return proxy(DataSource.class, database, (proxy, method, arguments) -> {
            final Object result = call(method, database, arguments);
            return (result instanceof Connection connection) ? watched(connection) : result;
        });
    }

    private Connection watched(final Connection connection) {
        return proxy(Connection.class, connection, (proxy, method, arguments) -> {
            Throwable failure = null;
            switch (method.getName()) {
                case "setAutoCommit" -> {
                    if (events.isEmpty()) {
                        beforeBegin.run();
                    }
                    events.add("setAutoCommit(" + arguments[0] + ')');
                }
                case COMMIT -> {
                    events.add(COMMIT);
                    failure = atCommit;
                }
                case ROLLBACK -> {
                    events.add(ROLLBACK);
                    failure = atRollback;
                }
                default -> {
                    // The other calls are neither noted nor made to fail.
                }
            }
            if (failure != null) {
                throw failure;
            }
            final Object result = call(method, connection, arguments);
            return "createStatement".equals(method.getName()) ? watched((Statement) result) : result;
        });
    }

    private Statement watched(final Statement statement) {
        return proxy(Statement.class, statement, (proxy, method, arguments) -> {
            final Object result = call(method, statement, arguments);
            if (method.getName().startsWith("execute")) {
                statements++;
                if (statements == watchedNumber) {
                    afterStatement.run();
                }
            }
            return result;
        });
    }

    private static Object call(final Method method, final Object target, final Object... arguments) throws Throwable {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static <T> T proxy(final Class<T> type, final T target, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(target.getClass().getClassLoader(), new Class<?>[]{type}, handler));
    }
}
