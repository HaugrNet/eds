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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.WriteLimit;
import org.junit.jupiter.api.Test;

/**
 * <p>The place where a lock of a row is taken checks that the request was
 * counted: a DAO which was given the check by its manager refuses (in a test)
 * a lock which no count came before, so a path which was forgotten is found
 * by the tests, not by an outage. What isn't a lock is never checked: the
 * reads, the lock which the first account takes, and the flag which holds the
 * stored bytes.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LockSiteGuardTest extends DatabaseSetup {

    private static final long MEMBER = 5;

    private final WriteLimit limit = WriteLimit.of(null, 4, 8, System::currentTimeMillis, true);

    private DataDao guarded() {
        final DataDao guarded = new DataDao(entityManager);
        guarded.guardLocks(what -> limit.requireCounted(entityManager, what));

        return guarded;
    }

    private record Lock(String name, Consumer<DataDao> take) {
    }

    private List<Lock> locks() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        final MemberEntity member = dao.find(MemberEntity.class, MEMBER_1_ID);
        final TrusteeEntity trustee = dao.findTrusteeByCircleAndMember(CIRCLE_1_ID, MEMBER_1_ID);
        final MetadataEntity root = new DataDao(entityManager).findRootByMemberCircle(member.getId(), CIRCLE_1_ID);
        final List<Lock> locks = new ArrayList<>();
        locks.add(new Lock("lockMetadata", d -> d.lockMetadata(root)));
        locks.add(new Lock("lockObject", d -> d.lockObject(root)));
        locks.add(new Lock("lockCircle", d -> d.lockCircle(circle)));
        locks.add(new Lock("findAndLockCircle", d -> d.findAndLockCircle(circle.getId())));
        locks.add(new Lock("lockCircleIfThere", d -> d.lockCircleIfThere(circle.getId())));
        locks.add(new Lock("lockCirclesWhichAreThere", d -> d.lockCirclesWhichAreThere(List.of(circle))));
        locks.add(new Lock("lockCircles", d -> d.lockCircles(List.of(circle))));
        locks.add(new Lock("lockRowsOfCircle", d -> d.lockRowsOfCircle(circle)));
        locks.add(new Lock("lockMemberIfThere", d -> d.lockMemberIfThere(member.getId())));
        locks.add(new Lock("lockMemberAloneIfThere", d -> d.lockMemberAloneIfThere(member.getId(), LockTimeout.turnMillis())));
        locks.add(new Lock("lockOneOfManyMembers", d -> d.lockOneOfManyMembers(member.getId())));
        locks.add(new Lock("lockChainRootIfThere", d -> d.lockChainRootIfThere(member.getId())));
        locks.add(new Lock("holdMemberIfThere", d -> d.holdMemberIfThere(member)));
        locks.add(new Lock("holdTrusteeIfThere", d -> d.holdTrusteeIfThere(trustee)));
        locks.add(new Lock("lockTrusteeIfThere", d -> d.lockTrusteeIfThere(trustee)));
        locks.add(new Lock("lockOneOfManyTrustees", d -> d.lockOneOfManyTrustees(trustee)));
        locks.add(new Lock("lockManyTrustees", d -> d.lockManyTrustees(List.of(trustee))));
        locks.add(new Lock("lockStoredBytes", CommonDao::lockStoredBytes));
        locks.add(new Lock("lockData", d -> d.lockData(1)));
        locks.add(new Lock("lockContentWithThumbnails", d -> d.lockContentWithThumbnails(root)));
        locks.add(new Lock("deleteContent", d -> d.deleteContent(root)));
        return locks;
    }

    @Test
    void testEveryLockHelperAsksForTheCountFirst() {
        final DataDao guarded = guarded();

        for (final Lock lock : locks()) {
            final Consumer<DataDao> take = lock.take();
            final IllegalStateException missed = assertThrows(IllegalStateException.class, () -> take.accept(guarded), lock.name());
            // The helpers which lock through another name that one.
            final String named = switch (lock.name()) {
                case "lockObject" -> "lockMetadata";
                default -> lock.name();
            };
            assertTrue(missed.getMessage().contains(named), lock.name() + ": " + missed.getMessage());
        }
    }

    @Test
    void testTheSetBasedDeletesOfEntriesAskForTheCountFirst() {
        final FeatureDao features = new FeatureDao(entityManager);
        features.guardLocks(what -> limit.requireCounted(entityManager, what));

        final CircleFeatureEntity feature = new CircleFeatureEntity();
        final List<EntryEntity> none = List.of();
        final IllegalStateException removal = assertThrows(IllegalStateException.class, () -> features.deleteEntriesOf(feature));
        final IllegalStateException prune = assertThrows(IllegalStateException.class, () -> features.deleteEntries(none));

        assertTrue(removal.getMessage().contains("deleteEntriesOf"), removal.getMessage());
        assertTrue(prune.getMessage().contains("deleteEntries"), prune.getMessage());
    }

    @Test
    void testALockWhichWasCountedIsTaken() {
        final DataDao guarded = guarded();
        limit.enter(MEMBER, dao);

        final List<String> refused = new ArrayList<>();
        for (final Lock lock : locks()) {
            // The row may be gone or not belong to the test data: what counts is that the check let it through.
            try {
                lock.take().accept(guarded);
            } catch (IllegalStateException missed) {
                refused.add(lock.name() + ": " + missed.getMessage());
            } catch (RuntimeException _) {
                // Not the check.
                continue;
            }
        }

        assertEquals(List.of(), refused);
    }

    private static final Path MAIN = Path.of("src/main/java/net/haugr/eds/core");
    /** What takes a row lock, in any case. */
    private static final List<String> LOCKING = List.of("for update", "for share", "for no key update", "for key share", "lock table",
            "pessimistic_", "setlockmode", "lockmodetype", "lock_content_of_circle", "select_free", "locked_in_order");
    /** The constants of the model which hold the text of a lock, and are not named by one of the words above: none, so far. */
    private static final Map<String, String> NAMED_ELSEWHERE = Map.of();
    /** What changes rows at once, and so waits for a row which another holds. */
    private static final List<String> WRITING = List.of("executeupdate", "update eds_", "delete from");
    /** A method of a DAO of the model which locks, and takes no count on purpose: the lock of the first account, the refresh of a row held already. */
    private static final Set<String> NO_COUNT = Set.of("refresh", "lockForTheFirstAccount", "lockSetup");
    /** Methods which change rows and do not ask: the caller of each is counted, timed or a background job (see the reason at each). */
    private static final Map<String, String> UNGUARDED_WRITES = Map.ofEntries(
            Map.entry("save", "a persist or update of one entity by the counted managers, and the session row of a login, which is timed"),
            Map.entry("deleteCircle", "called by the delete of a Circle, which took the rows of the Circle (guarded) first"),
            Map.entry("deleteInvitations", "called under the lock of the Circle (guarded) by the counted removal, demotion, deletion and invalidation, and by the start of a rotation"),
            Map.entry("writeStoredBytes", "called after lockStoredBytes (guarded) by the counted writes and the upload, which is timed"),
            Map.entry("removeOldSessions", "called by a login, which is exempt from the count, after it saved its own Session"),
            Map.entry("removeSessions", "called by the rekey, the recovery and the delete of an account, which are counted"),
            Map.entry("removeAllSessions", "called by the work of the MasterKey, which is the Stone Administrator's"),
            Map.entry("removeSessionsNotSealedWith", "called by the work of the MasterKey, which is the Stone Administrator's"),
            Map.entry("beginAttempt", "called by the count of attempts at a passphrase, which has its own limit on the wait"),
            Map.entry("clearFailedLogins", "called by the count of attempts (own limit on the wait) and by the counted change of a passphrase"),
            Map.entry("updateContentKey", "called by the upload after it took the content row (guarded), and it is timed"),
            Map.entry("updateSanityStatus", "called after updateSanityStatusIfFree or updateSanityStatusIfFreeAndNotFailed took the row"));
    /** The classes of the model which lock for the work outside the writes of requests: the schema, the rotation and the stream of content. */
    private static final Set<String> NO_COUNT_FILES = Set.of("SchemaManager.java", "RotationDao.java", "EncryptedDataStore.java");
    /** The managers which write with no count, and why: the Stone Administrator's own work and the background work, one at a time. */
    private static final Set<String> NO_COUNT_MANAGERS = Set.of("MasterKeyRotationManager.java", "SanityManager.java", "RotationManager.java",
            "SettingManager.java", "StatusManager.java", "MasterKeyManager.java");

    /** The text of the file as code: comments and blank space at the end of the lines taken away. */
    private static List<String> code(final Path file) throws IOException {
        final List<String> lines = new ArrayList<>();
        boolean inComment = false;
        for (final String raw : Files.readAllLines(file)) {
            final StringBuilder kept = new StringBuilder();
            int i = 0;
            while (i < raw.length()) {
                if (inComment) {
                    final int end = raw.indexOf("*/", i);
                    if (end < 0) {
                        i = raw.length();
                    } else {
                        inComment = false;
                        i = end + 2;
                    }
                } else if (raw.startsWith("/*", i)) {
                    inComment = true;
                    i += 2;
                } else if (raw.startsWith("//", i)) {
                    i = raw.length();
                } else {
                    kept.append(raw.charAt(i));
                    i++;
                }
            }
            lines.add(kept.toString().stripTrailing());
        }

        return lines;
    }

    /** The name of the member which a line at the indent of a member begins, or null: a method or constructor header, not a field or a statement. */
    private static String methodNameOf(final String line) {
        if (!line.startsWith("    ") || line.startsWith("     ") || line.isBlank() || line.endsWith(";") || line.contains("\"")) {
            return null;
        }
        final String text = line.strip();
        final int paren = text.indexOf('(');
        if ((paren <= 0) || text.startsWith("@") || text.startsWith("}") || text.startsWith("return ")) {
            return null;
        }
        final String head = text.substring(0, paren);
        if (head.contains("=") || head.contains(" class ") || head.contains(" record ") || head.contains(" enum ") || head.contains(" interface ")) {
            return null;
        }
        final String[] words = head.strip().split(" ");

        return words[words.length - 1];
    }

    /** The members of the file with a method body: name, and the code lines from the header to the closing brace at the indent of a member. */
    private static Map<String, List<String>> methods(final List<String> lines) {
        final Map<String, List<String>> methods = new LinkedHashMap<>();
        String name = null;
        List<String> body = null;
        for (final String line : lines) {
            if (name == null) {
                name = methodNameOf(line);
                if (name != null) {
                    body = new ArrayList<>();
                }
            }
            if (name != null) {
                body.add(line);
                if ("    }".equals(line)) {
                    methods.merge(name, body, (a, b) -> {
                        final List<String> both = new ArrayList<>(a);
                        both.addAll(b);
                        return both;
                    });
                    name = null;
                }
            }
        }

        return methods;
    }

    private static String nameOf(final Path file) {
        return file.toFile().getName();
    }

    private static List<Path> javaFiles(final Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }

    private static boolean writes(final List<String> body) {
        final String text = String.join("\n", body).toLowerCase(Locale.ROOT);

        return WRITING.stream().anyMatch(text::contains);
    }

    private static boolean locks(final List<String> body) {
        final String text = String.join("\n", body).toLowerCase(Locale.ROOT);

        return LOCKING.stream().anyMatch(text::contains);
    }

    /**
     * The helpers are guarded by hand, so this reads the sources of the model: a method which locks a row (a native FOR
     * UPDATE or FOR SHARE, a pessimistic lock mode, a lock mode it is given, a table lock), in any case and in any
     * folder of the model, has to ask for the count with its own name, {@code guarded("name")}, in code, not in a
     * comment. A new helper which forgets the check fails here, whether or not the list above knows it. Only the
     * members at the indent of a class are read (nested classes are not): the lock helpers are methods of the DAOs.
     */
    @Test
    void testNoMethodWhichLocksForgetsToAskForTheCount() throws IOException {
        final List<String> holes = new ArrayList<>();
        final List<String> seen = new ArrayList<>();

        for (final Path file : javaFiles(MAIN.resolve("model"))) {
            if (NO_COUNT_FILES.contains(nameOf(file))) {
                continue;
            }
            for (final Map.Entry<String, List<String>> method : methods(code(file)).entrySet()) {
                if (locks(method.getValue()) || writes(method.getValue())) {
                    if (locks(method.getValue())) {
                        seen.add(method.getKey());
                    }
                    final String asks = "guarded(\"" + method.getKey() + "\")";
                    if (!NO_COUNT.contains(method.getKey()) && !UNGUARDED_WRITES.containsKey(method.getKey()) && !String.join("\n", method.getValue()).contains(asks)) {
                        holes.add(nameOf(file) + "." + method.getKey());
                    }
                }
            }
        }

        assertEquals(List.of(), holes, "A method locks without asking for the count with its own name");
        // The scan must see the helpers it is about.
        assertTrue(seen.containsAll(List.of("lockMetadata", "lockData", "lockCircle", "lockChainRootIfThere", "lockOneOfManyMembers", "holdMemberIfThere",
                "holdTrusteeIfThere", "lockOneOfManyTrustees", "deleteContentOfCircle", "updateSanityStatusIfFree", "updateSanityStatusIfFreeAndNotFailed")), seen.toString());
        assertTrue(seen.stream().noneMatch(name -> name.equals(name.toUpperCase(Locale.ROOT))), "A constant is read as a method: " + seen);
    }

    /**
     * The text of a lock which is kept in a constant is not in the body of the method which takes it, so the scan above does not
     * see the method by it: every constant of the model whose text locks rows has a name which one of the words of the scan knows,
     * so the methods which use it are found by the name; a new constant of this kind fails here until it is named there.
     */
    @Test
    void testEveryLockStatementInAConstantIsNamedInTheScan() throws IOException {
        final Pattern constant = Pattern.compile("static final String (\\w+)\\s*+=\\s*+([^;]*+);");
        final List<String> unnamed = new ArrayList<>();
        final List<String> seen = new ArrayList<>();

        for (final Path file : javaFiles(MAIN.resolve("model"))) {
            final Matcher matcher = constant.matcher(String.join("\n", code(file)));
            while (matcher.find()) {
                final String text = matcher.group(2).toLowerCase(Locale.ROOT);
                final String name = matcher.group(1).toLowerCase(Locale.ROOT);
                if (LOCKING.stream().anyMatch(text::contains)) {
                    seen.add(matcher.group(1));
                    if (LOCKING.stream().noneMatch(name::contains) && !NAMED_ELSEWHERE.containsKey(matcher.group(1))) {
                        unnamed.add(nameOf(file) + "." + matcher.group(1));
                    }
                }
            }
        }

        assertEquals(List.of(), unnamed, "A constant holds the text of a lock and its name is not one of the words of the scan");
        assertTrue(seen.containsAll(List.of("SELECT_FREE", "SELECT_FREE_NOT_FAILED", "LOCKED_IN_ORDER", "LOCK_CONTENT_OF_CIRCLE")), seen.toString());
    }

    /**
     * The managers and beans which write or lock with the entity manager directly, outside the model, have to count the
     * request, or mark it as left out on purpose, or limit its wait for a lock: a class which does none of these is a
     * writer which waits for a row without a limit. The Stone Administrator's work and the background work are named.
     */
    @Test
    void testNoManagerWhichUpdatesOrLocksLeavesTheWaitUnlimited() throws IOException {
        final List<String> holes = new ArrayList<>();

        for (final Path file : javaFiles(MAIN)) {
            final String folder = MAIN.relativize(file).toString();
            if (folder.startsWith("model") || folder.startsWith("stream") || NO_COUNT_MANAGERS.contains(nameOf(file))) {
                continue;
            }
            final String text = String.join("\n", code(file));
            final String lower = text.toLowerCase(Locale.ROOT);
            final boolean writes = lower.contains("executeupdate") || lower.contains("setlockmode") || LOCKING.stream().anyMatch(lower::contains);
            if (writes && !text.contains("enterWrite") && !text.contains("exemptFromTheCount") && !text.contains("limitLockWait")) {
                holes.add(nameOf(file));
            }
        }

        assertEquals(List.of(), holes, "A class updates or locks without the count or a limit on the wait");
    }

    /** What locks or changes rows of Members or Trustees by a statement and passes no queue, and why it may. */
    private static final Map<String, String> WITHOUT_THE_QUEUE = Map.of(
            "CommonDao.lockOneOfManyMembers", "for many Members, none of which is held later; its callers are named below",
            "CommonDao.lockOneOfManyTrustees", "for many Trustees, none of which is held later; its callers are named below",
            "CommonDao.lockManyTrustees", "all the Trustees of a Member, none of which is held later; its callers are named below",
            "CommonDao.beginAttempt", "the count of attempts at a passphrase, in a transaction of its own",
            "CommonDao.clearFailedLogins", "the count of attempts in a transaction of its own, or a Member whose row is locked");
    /** The queries of the entities which do: the sanity job, in a transaction which holds nothing. */
    private static final List<String> QUERIES_WITHOUT_THE_QUEUE = List.of("member.removeExpiredInvitations");
    /** Who locks many rows and passes no queue: the transaction holds none of them later. */
    private static final Map<String, String> LOCKING_MANY = Map.of(
            "ProcessMemberManager.rekeyAndRewrap", "all the Trustee rows of a Member who gets new keys, under the locks of their Circles",
            "ProcessMemberManager.rotateAfterLeaving", "all the Trustee rows of a Member who is deleted, under the locks of their Circles",
            "ProcessMemberManager.invalidate", "all the Trustee rows of the own account, under the locks of their Circles",
            "ProcessTrusteeManager.alterSecrets", "the Trustees who get a secret, under the lock of their Circle",
            "MasterKeyRotationManager.endInvitations", "the pending invitations, which nobody holds");
    /** Who takes the queue of a Member alone, as the first lock of the transaction. */
    private static final Map<String, String> ALONE = Map.of(
            "ProcessMemberManager.lockAloneAndReread", "the deletion of another account and the change of its role",
            "AbstractManager.lockAloneAndRereadMember", "the deletion and the invalidation of the own account");

    /**
     * Whoever holds or locks the row of a Member or a Trustee passes its queue first ({@link Turnstile}), before anything is
     * flushed, or the job which replaces the MasterKey can wait for ever, or for a transaction which waits for it. This finds
     * what names the two tables or their entities in a statement which locks or changes rows. It reads text: a change of an
     * entity, which Hibernate writes, is not seen; on PostgreSQL turnstile-guard.sql finds it in what the tests run.
     */
    @Test
    void testWhoeverLocksAMemberOrATrusteePassesItsQueueBeforeTheFlush() throws IOException {
        final Pattern rows = Pattern.compile("(?:from|update|into) (?:eds_members|eds_trustees|MemberEntity|TrusteeEntity)\\b|\\bTRUSTEE_BY_ID\\b", Pattern.CASE_INSENSITIVE);
        final List<String> without = new ArrayList<>();
        final List<String> late = new ArrayList<>();
        final List<String> many = new ArrayList<>();
        final List<String> alone = new ArrayList<>();
        final List<String> queries = new ArrayList<>();

        for (final Path file : javaFiles(MAIN)) {
            final String type = nameOf(file).replace(".java", "");
            final List<String> lines = code(file);
            for (final Map.Entry<String, List<String>> method : methods(lines).entrySet()) {
                final String text = String.join("\n", method.getValue());
                final String name = type + '.' + method.getKey();
                final int queue = Math.max(text.indexOf("Turnstile.MEMBERS.take(entityManager"), text.indexOf(".pass(entityManager"));
                if (rows.matcher(text).find() && (locks(method.getValue()) || writes(method.getValue()))) {
                    if (queue < 0) {
                        without.add(name);
                    } else if (queue > text.indexOf("entityManager.flush()")) {
                        late.add(name);
                    }
                }
                final int lock = Math.max(text.indexOf("lockOneOfMany"), text.indexOf("lockManyTrustees"));
                if (text.contains("lockMemberAloneIfThere(") && !"lockMemberAloneIfThere".equals(method.getKey())) {
                    alone.add(name);
                }
                if ((lock >= 0) && !method.getKey().startsWith("lockOneOfMany") && !"lockManyTrustees".equals(method.getKey()) && ((queue < 0) || (queue > lock))) {
                    many.add(name);
                }
            }
            Pattern.compile("name = \"([\\w.]+)\",\\s*query = \"(?:delete from|update) (?:Member|Trustee)Entity", Pattern.CASE_INSENSITIVE)
                    .matcher(String.join("\n", lines)).results().forEach(query -> queries.add(query.group(1)));
        }

        assertEquals(List.of(), late, "The queue is passed after the flush, which may write the row");
        assertEquals(WITHOUT_THE_QUEUE.keySet(), Set.copyOf(without), "Who locks or changes Members or Trustees without their queue");
        assertEquals(LOCKING_MANY.keySet(), Set.copyOf(many), "Who locks without the queue");
        assertEquals(ALONE.keySet(), Set.copyOf(alone), "Who takes the queue of a Member alone, which nobody may do who has passed it");
        assertEquals(QUERIES_WITHOUT_THE_QUEUE, queries);
    }

    /** The scan itself reads a comment as nothing, and joins nothing it should not: its own helpers, on samples. */
    @Test
    void testTheScanReadsCodeNotComments() throws IOException {
        final Path sample = Files.createTempFile("scan", ".java");
        try {
            Files.writeString(sample, String.join("\n",
                    "class Sample {",
                    "    // guarded(\"lockIt\") is only said here",
                    "    void lockIt(final int a,",
                    "                final int b) {",
                    "        final var q = \"select id from t FOR share\";",
                    "    }",
                    "}", ""));
            final Map<String, List<String>> methods = methods(code(sample));

            assertEquals(List.of("lockIt"), List.copyOf(methods.keySet()));
            assertTrue(locks(methods.get("lockIt")), "A wrapped header is one method, and the lock is found in any case");
            assertTrue(!String.join("\n", methods.get("lockIt")).contains("guarded(\"lockIt\")"), "A comment asks for nothing");
        } finally {
            Files.delete(sample);
        }
    }

    @Test
    void testWhatIsNoLockIsNeverChecked() {
        final DataDao guarded = guarded();

        assertDoesNotThrow(guarded::holdStoredBytes);
        assertDoesNotThrow(guarded::lockForTheFirstAccount);
        assertDoesNotThrow(() -> guarded.refresh(dao.find(CircleEntity.class, CIRCLE_1_ID)));
        assertDoesNotThrow(() -> guarded.find(CircleEntity.class, CIRCLE_1_ID));
        assertEquals(0, limit.inUse());
    }

    /** The long wait is for the queue of the Member alone: the Circles which are locked next are waited for as by any other write. */
    @Test
    void testTheLongWaitForTheQueueOfAMemberEndsWithIt() {
        final long before = dao.limitLockWait(LockTimeout.millis());
        try {
            assertTrue(dao.lockMemberAloneIfThere(dao.find(MemberEntity.class, MEMBER_1_ID).getId(), LockTimeout.turnMillis()));
            assertEquals(LockTimeout.millis(), dao.limitLockWait(LockTimeout.millis()));
        } finally {
            dao.restoreLockWait(before);
        }
    }

    @Test
    void testADaoWhichWasNotGivenTheCheckLocksAsBefore() {
        final DataDao bare = new DataDao(entityManager);

        assertDoesNotThrow(bare::lockStoredBytes);
        assertDoesNotThrow(() -> bare.lockCircle(dao.find(CircleEntity.class, CIRCLE_1_ID)));
    }
}
