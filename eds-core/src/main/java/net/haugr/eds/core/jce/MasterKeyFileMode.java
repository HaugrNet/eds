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
package net.haugr.eds.core.jce;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Tells the operator when the file of a MasterKey source can be read by
 * other users of the computer: whoever can read it and a copy of the
 * database can read everything. The file is still read, as refusing it
 * would keep stones from starting which run as they were set up (a
 * Kubernetes secret is mounted readable by all unless its mode is set); the
 * stone warns in its log instead, once for each file, without naming it.</p>
 *
 * <p>Only a POSIX file system has the modes to look at; elsewhere, and when
 * the modes can't be read, nothing is said.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyFileMode {

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyFileMode.class);

    static final String WARNING = "The MasterKey file can be read by other users of this computer (its group or others may "
            + "read it): with it and a copy of the database everything can be read. Make it readable only by the user "
            + "who runs the stone (chmod 600).";

    /** The most files remembered as warned about; beyond it the oldest is forgotten, so the list stays small. */
    static final int MAX_WARNED = 64;

    /** The files warned about, oldest first, so a stone which reads one again doesn't repeat it. An immutable list, replaced as a whole. */
    private static final AtomicReference<List<Path>> WARNED = new AtomicReference<>(List.of());

    private MasterKeyFileMode() {
        // Only static methods.
    }

    /**
     * Whether the group or others may read the file.
     *
     * @param path The file of a MasterKey source
     * @return True if its group or others may read it, false if not or if
     *         its modes can't be read
     */
    static boolean exposed(final Path path) {
        try {
            final Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path);
            return permissions.contains(PosixFilePermission.GROUP_READ) || permissions.contains(PosixFilePermission.OTHERS_READ);
        } catch (UnsupportedOperationException | IOException _) {
            return false;
        }
    }

    /**
     * Warns in the log if the file is exposed, once for each file.
     *
     * @param path The file of a MasterKey source
     * @return True if it warned now
     */
    static boolean warnIfExposed(final Path path) {
        if (exposed(path) && remember(path.toAbsolutePath().normalize())) {
            LOGGER.warn(WARNING);
            return true;
        }
        return false;
    }

    private static boolean remember(final Path file) {
        List<Path> known;
        List<Path> next;
        do {
            known = WARNED.get();
            if (known.contains(file)) {
                return false;
            }
            final List<Path> grown = new ArrayList<>(known);
            if (grown.size() >= MAX_WARNED) {
                grown.removeFirst();
            }
            grown.add(file);
            next = List.copyOf(grown);
        } while (!WARNED.compareAndSet(known, next));

        return true;
    }
}
