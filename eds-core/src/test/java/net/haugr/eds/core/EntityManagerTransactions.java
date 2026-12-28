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

import jakarta.persistence.EntityManager;
import jakarta.transaction.Status;
import jakarta.transaction.UserTransaction;

/**
 * The transactions of the container, which are the real ones of an entity manager here.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntityManagerTransactions implements UserTransaction {

    private final EntityManager entityManager;
    private final String first;

    /** @param first The statement each transaction begins with */
    EntityManagerTransactions(final EntityManager entityManager, final String first) {
        this.entityManager = entityManager;
        this.first = first;
    }

    @Override
    public void begin() {
        entityManager.getTransaction().begin();
        entityManager.createNativeQuery(first).executeUpdate();
    }

    @Override
    public void commit() {
        entityManager.getTransaction().commit();
    }

    @Override
    public void rollback() {
        entityManager.getTransaction().rollback();
    }

    @Override
    public void setRollbackOnly() {
        entityManager.getTransaction().setRollbackOnly();
    }

    @Override
    public int getStatus() {
        return entityManager.getTransaction().isActive() ? Status.STATUS_ACTIVE : Status.STATUS_NO_TRANSACTION;
    }

    @Override
    public void setTransactionTimeout(final int seconds) {
        // The transactions of the tests have no timeout.
    }
}
