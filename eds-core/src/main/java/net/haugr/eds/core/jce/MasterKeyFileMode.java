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
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Tells the operator when the file of a MasterKey source can be read by
 * other users of the computer: whoever can read it and a copy of the
 * database can read everything. A source the stone is started with (the
 * current one and the next one) is still read, as refusing it
 * would keep stones from starting which run as they were set up (a
 * Kubernetes secret is mounted readable by all unless its mode is set); the
 * stone warns in its log instead, once for each file, without naming it.
 * A file which a request names (the claim of a new stone, the confirmation of
 * the MasterKey) is refused if it is exposed or another user's.</p>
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

    static final String REFUSED = "The MasterKey source could not be read (a file which a request names must be readable only by the user who runs the "
            + "stone, and be theirs).";

    private static final String UID = "unix:uid";
    private static final Path PROCESS = Path.of("/proc/self");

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
            return exposed(Files.getPosixFilePermissions(path));
        } catch (UnsupportedOperationException | IOException _) {
            return false;
        }
    }

    /**
     * Whether the group or others may read a file of these modes.
     *
     * @param permissions The modes of the file
     * @return True if its group or others may read it
     */
    static boolean exposed(final Set<PosixFilePermission> permissions) {
        return permissions.contains(PosixFilePermission.GROUP_READ) || permissions.contains(PosixFilePermission.OTHERS_READ);
    }

    /**
     * Whether another user than the one who runs the stone owns the file. Only where the stone can tell who runs it
     * (Linux, by the owner of {@code /proc/self}); elsewhere, and when the owners can't be read, false.
     *
     * @param path The file of a MasterKey source
     * @return True if it is another user's
     */
    static boolean ownedByAnother(final Path path) {
        return ownedByAnother(path, PROCESS);
    }

    static boolean ownedByAnother(final Path path, final Path process) {
        try {
            final Object owner = Files.getAttribute(path, UID);
            final Object runner = Files.getAttribute(process, UID);
            return !owner.equals(runner);
        } catch (UnsupportedOperationException | IllegalArgumentException | IOException _) {
            return false;
        }
    }

    /**
     * Refuses the file of a source which a request names, if it is exposed or another user's: such a file is no
     * secret of the one who runs the stone (a file of the system, which every user can read, is the same on every
     * computer of its kind), and a stone set up with it is open to whoever has its database. Who names a source in a
     * request is not the one who runs the stone, so the stone doesn't only warn, as it does for the sources it is
     * started with.
     *
     * @param path The file of a MasterKey source which a request named
     * @throws EDSException if it is exposed, or another user's
     */
    static void refuseIfExposed(final Path path) {
        if (exposed(path) || ownedByAnother(path)) {
            throw new EDSException(ReturnCode.NETWORK_ERROR, REFUSED);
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
