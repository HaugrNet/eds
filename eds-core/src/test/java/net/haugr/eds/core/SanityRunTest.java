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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.DueObject;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * <p>What a run of the sanity check reads, and in which order: the Data
 * Objects whose check is the longest ago first, up to a percentage of the
 * storage capacity. Those which can't be checked are remembered, raise the
 * alarm and hold up nothing.</p>
 *
 * <p>The Data Objects have no content, so each counts
 * {@link SchemaManager#OBJECT_BYTES} and a limit is a number of them. The
 * fourth one is named "4", and was checked before the fifth.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityRunTest extends DatabaseSetup {

    private static final LocalDateTime LONG_AGO = LocalDateTime.of(2001, 1, 1, 0, 0);

    /** The transaction of the check of these fails, as with a read which runs into the timeout. */
    private final Set<Long> failing = new HashSet<>();
    /** The check of these ends by what nobody expects. */
    private final Set<Long> broken = new HashSet<>();
    /** The read of these fails with an SQL state, or with none. */
    private final Map<Long, SQLException> states = new HashMap<>();
    /** What happens while these are read. */
    private final Map<Long, Runnable> meanwhile = new HashMap<>();
    private final List<Long> tried = new ArrayList<>();
    private final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
    private final Settings mine = newSettings();

    /** The report is one for the JVM: each test begins as after a run which found nothing. */
    @BeforeEach
    void runWhichFindsNothing() {
        bean(1).sanitize();
        assertAlarm(0, false);
        assertEquals(0, SanityReport.current().run().due());
        tried.clear();
    }

    @Test
    void testARunStopsAtItsLimitAndTheNextGoesOnWithTheOldestWhichIsLeft() {
        final List<Long> ids = add(1, 5);
        // The highest id is the oldest.
        for (int i = 0; i < ids.size(); i++) {
            setChecked(ids.get(i), LONG_AGO.minusDays(i));
        }
        limitTo(2);

        bean(10).sanitize();
        assertEquals(List.of(ids.get(4), ids.get(3)), tried);
        bean(10).sanitize();
        assertEquals(List.of(ids.get(4), ids.get(3), ids.get(2), ids.get(1)), tried);
        bean(10).sanitize();
        assertEquals(ids.reversed(), tried);
    }

    @Test
    void testTheIdDecidesBetweenThoseOfOneDate() {
        final List<Long> ids = add(1, 5);
        ids.forEach(id -> setChecked(id, LONG_AGO));

        new SanitizerBean(manager(), mine, transaction, 2).sanitize();

        assertEquals(ids, tried);
        assertEquals(List.of(), manager().findNextBatch(manager().findDueDate(), 10, DueObject.FRONT));
    }

    @Test
    void testManyDataObjectsAreCheckedInOneRunWithTheDefaultSettings() {
        add(1, 2_500);

        new SanitizerBean(entityManager, settings).sanitize();

        assertEquals(2_500, SanityReport.current().run().checked());
        assertEquals(0, SanityReport.current().run().due());
    }

    @Test
    void testADataObjectLargerThanTheLimitIsChecked() {
        final long large = addLarge();
        add(1, 1);
        limitTo(3);

        bean(10).sanitize();

        assertEquals(List.of(large), tried);
        assertEquals(1, SanityReport.current().run().checked());
    }

    @ParameterizedTest
    @CsvSource({
            "2147483648,       1,   21474836",
            "2147483648,       99,  2126008764",
            "268435456000,     1,   2684354560",
            "268435456000,     99,  265751101440",
            "1125899906842624, 1,   11258999068426",
            "1125899906842624, 99,  1114640907774174",
            "1125899906842624, 100, 9223372036854775807",
            "1,                100, 9223372036854775807"})
    void testTheLimitIsAPercentageOfTheCapacity(final String capacity, final String percent, final long limit) {
        mine.set(StandardSetting.DATA_MAX_TOTAL_SIZE, capacity);
        mine.set(StandardSetting.SANITY_MAX_PERCENT, percent);

        assertEquals(limit, manager().findRunLimit());
    }

    @Test
    void testTheCapacityOfTheKindOfSystemCountsWithoutASetting() {
        mine.set(StandardSetting.SANITY_MAX_PERCENT, "50");

        assertEquals(SchemaManager.TEST_SYSTEM_BYTES / 100 * 50, manager().findRunLimit());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
            "monday,  180, 3,   3 % of the storage capacity, and 25 runs are made in 180 days; at least 4",
            "monday,  180, 4,   none",
            "monday,  3,   99,  99 % of the storage capacity, and 1 runs are made in 3 days; at least 100",
            "nightly, 180, 1,   none",
            "hourly,  5,   1,   none"})
    void testALimitWhichIsTooLowForTheAgeIsLogged(final String frequency, final String days, final String percent, final String expected) {
        mine.set(StandardSetting.SANITY_FREQUENCY, frequency);
        mine.set(StandardSetting.SANITY_INTERVAL, days);
        mine.set(StandardSetting.SANITY_MAX_PERCENT, percent);

        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            bean(10).sanitize();

            if (expected == null) {
                assertEquals(List.of(), log.warnings());
            } else {
                assertEquals(1, log.warnings().size());
                for (final String part : expected.split("; ")) {
                    assertTrue(log.warnings().getFirst().contains(part), log.warnings().getFirst());
                }
            }
        }
    }

    @Test
    void testADataObjectWhichIsYoungerThanTheAgeIsNotRead() {
        final List<Long> ids = add(1, 2);
        setChecked(ids.get(0), Utilities.newDate().minusDays(179));
        setChecked(ids.get(1), Utilities.newDate().minusDays(181));

        bean(10).sanitize();

        assertEquals(List.of(ids.get(1)), tried);
    }

    @Test
    void testWhatIsLeftIsTold() {
        add(1, 5);
        limitTo(2);

        bean(10).sanitize();

        assertEquals(2, SanityReport.current().run().checked());
        assertEquals(3, SanityReport.current().run().due());
        assertEquals(LONG_AGO.plusDays(3), SanityReport.current().run().oldestCheck());

        mine.set(StandardSetting.SANITY_INTERVAL, "0");
        bean(10).sanitize();
        assertEquals(0, SanityReport.current().run().due(), "nothing is due if the checks are switched off");
    }

    @Test
    void testARunEndsWhenTheCheckIsSwitchedOff() {
        final List<Long> ids = add(1, 5);
        meanwhile.put(ids.get(3), () -> mine.set(StandardSetting.SANITY_INTERVAL, "0"));
        final SanitizerBean bean = bean(10);

        try (LogCapture log = LogCapture.of(SanitizerBean.class)) {
            bean.sanitize();
            assertEquals(1, log.infos().stream().filter(line -> line.contains("switched off while it ran")).count());
        }
        assertEquals(ids.subList(0, 4), tried);
        assertFalse(SanityReport.current().run().enabled());
        assertFalse(SanityReport.current().checkFailed());
        assertEquals(4, SanityReport.current().run().checked());
        assertEquals(1, SanityReport.current().run().due(), "what the run left is told");

        mine.set(StandardSetting.SANITY_INTERVAL, "180");
        bean.sanitize();
        assertEquals(ids, tried);
        assertTrue(SanityReport.current().run().enabled());
        assertEquals(0, SanityReport.current().run().due());
    }

    @Test
    void testARememberedObjectIsKeptWhenTheCheckIsSwitchedOff() {
        final long remembered = add(1, 1).getFirst();
        failing.add(remembered);
        final SanitizerBean bean = bean(10);
        bean.sanitize();
        final long other = add(2, 1).getFirst();
        meanwhile.put(other, () -> mine.set(StandardSetting.SANITY_INTERVAL, "0"));

        bean.sanitize();
        assertEquals(List.of(remembered, other), tried);

        mine.set(StandardSetting.SANITY_INTERVAL, "180");
        bean.sanitize();
        assertEquals(List.of(remembered, other, remembered), tried);
        assertAlarm(1, false);
    }

    /** It was seen as switched off, and Data Objects were skipped: the second part doesn't go on. The end of the first part is logged between the two. */
    @Test
    void testARunWhichSawTheCheckSwitchedOffDoesNotGoOn() {
        final long remembered = add(1, 1).getFirst();
        failing.add(remembered);
        final SanitizerBean bean = bean(10);
        bean.sanitize();
        final List<Long> ids = add(2, SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW + 1);
        failing.addAll(ids);
        meanwhile.put(ids.get(SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW - 1), () -> mine.set(StandardSetting.SANITY_INTERVAL, "0"));
        tried.clear();

        final Logger logger = (Logger) LoggerFactory.getLogger(SanitizerBean.class.getName());
        final AppenderBase<ILoggingEvent> switchingOn = new AppenderBase<>() {
            @Override
            protected void append(final ILoggingEvent event) {
                if (event.getFormattedMessage().startsWith("A part of the sanity check stopped")) {
                    mine.set(StandardSetting.SANITY_INTERVAL, "180");
                }
            }
        };
        switchingOn.start();
        try (LogCapture log = LogCapture.of(SanitizerBean.class)) {
            logger.addAppender(switchingOn);
            bean.sanitize();
            assertEquals(1, log.infos().stream().filter(line -> line.contains("switched off while it ran")).count());
        } finally {
            logger.detachAppender(switchingOn);
            switchingOn.stop();
        }

        assertEquals(ids.subList(0, SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW), tried);
        assertTrue(SanityReport.current().run().enabled());
    }

    /** The first part came to the end, and the second one was cut off. */
    @Test
    void testSwitchingOffDoesNotEndTheAlarmForMore() {
        final List<Long> ids = add(1, 3);
        failing.addAll(ids);
        final SanitizerBean bean = bean(2);
        bean.sanitize();
        assertAlarm(0, true);

        failing.clear();
        tried.clear();
        meanwhile.put(ids.getFirst(), () -> mine.set(StandardSetting.SANITY_INTERVAL, "0"));
        bean.sanitize();
        assertEquals(List.of(ids.get(2), ids.get(0)), tried);
        assertAlarm(0, true);

        mine.set(StandardSetting.SANITY_INTERVAL, "180");
        bean.sanitize();
        assertAlarm(0, false);
    }

    /** The transaction of these ends well, as with a lock which another one holds. */
    @Test
    void testOneWhichIsMarkedWhileItIsReadCountsToTheLimit() {
        final List<Long> ids = add(1, 4);
        ids.forEach(id -> meanwhile.put(id, () -> setStatus(id, SanityStatus.FAILED)));
        limitTo(2);

        bean(10).sanitize();

        assertEquals(ids.subList(0, 2), tried);
        assertEquals(2, SanityReport.current().run().unresolved());
    }

    @Test
    void testTheCleaningCountsTheMarkedOnesAgain() {
        final long marked = add(1, 1).getFirst();
        setStatus(marked, SanityStatus.FAILED);
        bean(10).clean();
        assertEquals(1, SanityReport.current().failedTotal());

        setStatus(marked, SanityStatus.OK);
        bean(10).clean();
        assertEquals(0, SanityReport.current().failedTotal());
    }

    @Test
    void testAnAgeWhichIsMadeShorterCountsFromTheNextRun() {
        final List<Long> ids = add(1, 6);
        final long younger = ids.getLast();
        setChecked(younger, Utilities.newDate().minusDays(10));
        meanwhile.put(ids.getFirst(), () -> mine.set(StandardSetting.SANITY_INTERVAL, "1"));
        final SanitizerBean bean = bean(10);

        bean.sanitize();
        assertEquals(ids.subList(0, 5), tried);
        assertEquals(1, SanityReport.current().run().due(), "by the age which is set now");

        bean.sanitize();
        assertEquals(ids, tried);
        assertEquals(0, SanityReport.current().run().due());
    }

    /** As if it were switched off just after the run began. */
    @ParameterizedTest
    @ValueSource(strings = {"hourly", "nightly", "monday"})
    void testTheLimitCanBeAskedForWhileTheCheckIsSwitchedOff(final String frequency) {
        mine.set(StandardSetting.SANITY_FREQUENCY, frequency);
        mine.set(StandardSetting.SANITY_INTERVAL, "0");
        mine.set(StandardSetting.SANITY_MAX_PERCENT, "50");

        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            assertEquals(SchemaManager.TEST_SYSTEM_BYTES / 100 * 50, manager().findRunLimit());
            assertEquals(List.of(), log.warnings());
        }
    }

    /** Those which fail are left out by the next run until it has seen the others, and an object fails twice before it raises the alarm. */
    @Test
    void testFailuresInARowDoNotHoldUpWhatIsBehindThem() {
        final List<Long> ids = add(1, 7);
        failing.addAll(ids.subList(0, 6));
        final SanitizerBean bean = bean(100);

        bean.sanitize();
        assertEquals(ids.subList(0, 5), tried);
        assertAlarm(0, false);
        assertEquals(5, SanityReport.current().run().unresolved());

        tried.clear();
        bean.sanitize();
        assertEquals(List.of(ids.get(5), ids.get(6), ids.get(0), ids.get(1), ids.get(2), ids.get(3), ids.get(4)), tried);
        assertAlarm(5, false);
        assertEquals(1, SanityReport.current().run().checked());

        failing.clear();
        bean.sanitize();
        assertAlarm(0, false);
    }

    @Test
    void testACheckWhichEndsTheRunRaisesTheAlarmAtOnceAndIsTriedLast() {
        final List<Long> ids = add(1, 2);
        broken.add(ids.getFirst());
        final SanitizerBean bean = bean(100);

        assertThrows(LinkageError.class, bean::sanitize);
        assertAlarm(1, false);
        assertTrue(SanityReport.current().checkFailed());

        assertThrows(LinkageError.class, bean::sanitize);
        assertEquals(List.of(ids.getFirst(), ids.getLast(), ids.getFirst()), tried);
        assertAlarm(1, false);
        assertThrows(LinkageError.class, bean::sanitize);
        assertAlarm(1, false);

        broken.clear();
        bean.sanitize();
        assertAlarm(0, false);
        assertFalse(SanityReport.current().checkFailed());
    }

    @Test
    void testARememberedObjectHasItsTurnWithinTheLimit() {
        final List<Long> ids = add(1, 20);
        failing.add(ids.getFirst());
        limitTo(4);
        final SanitizerBean bean = bean(100);
        bean.sanitize();
        assertEquals(ids.subList(0, 4), tried);

        tried.clear();
        failing.clear();
        bean.sanitize();

        assertEquals(List.of(ids.get(4), ids.get(5), ids.getFirst()), tried);
        assertAlarm(0, false);
    }

    @Test
    void testARememberedObjectIsTriedAlsoIfALargeOneUsesUpTheLimit() {
        final long remembered = add(1, 1).getFirst();
        failing.add(remembered);
        limitTo(2);
        final SanitizerBean bean = bean(100);
        bean.sanitize();
        final long large = addLarge();
        add(2, 1);
        tried.clear();

        bean.sanitize();

        assertEquals(List.of(large, remembered), tried);
        assertAlarm(1, false);
    }

    @Test
    void testARememberedObjectIsTriedWhateverItsAge() {
        final long remembered = add(1, 1).getFirst();
        failing.add(remembered);
        final SanitizerBean bean = bean(100);
        bean.sanitize();
        setChecked(remembered, Utilities.newDate());

        bean.sanitize();

        assertEquals(List.of(remembered, remembered), tried);
        assertAlarm(1, false);

        mine.set(StandardSetting.SANITY_INTERVAL, "0");
        bean.sanitize();
        assertEquals(2, tried.size(), "nothing is tried if the checks are switched off");
        assertAlarm(1, false);
    }

    @Test
    void testARememberedObjectWhichIsDeletedOrReplacedIsForgotten() {
        final List<Long> ids = add(1, 2);
        failing.addAll(ids);
        final SanitizerBean bean = bean(100);
        bean.sanitize();
        bean.sanitize();
        assertAlarm(2, false);

        failing.clear();
        assertEquals(1, entityManager.createQuery("delete from DataEntity d where d.id = :id").setParameter("id", ids.getFirst()).executeUpdate());
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.checksum = :checksum, d.sanityChecked = :now where d.id = :id")
                .setParameter("checksum", checksumOfNothing(HashAlgorithm.SHA_384)).setParameter("now", Utilities.newDate()).setParameter("id", ids.getLast()).executeUpdate());
        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            bean.sanitize();
            assertEquals(List.of(), log.errors());
        }

        assertAlarm(0, false);
        assertEquals(1, SanityReport.current().run().checked());
    }

    @Test
    void testMoreThanThereIsRoomForKeepTheAlarmUntilTheLastIsMended() {
        final List<Long> ids = add(1, 4);
        failing.addAll(ids);
        final SanitizerBean bean = bean(3);

        bean.sanitize();
        assertAlarm(0, true);

        failing.retainAll(List.of(ids.getLast()));
        bean.sanitize();
        assertAlarm(0, true);
        bean.sanitize();
        assertAlarm(1, false);
        bean.sanitize();
        assertAlarm(1, false);

        failing.clear();
        bean.sanitize();
        assertAlarm(0, false);
    }

    @Test
    void testARunWhichEndsAtItsLimitDoesNotEndTheAlarmForMore() {
        final List<Long> ids = add(1, 4);
        failing.addAll(ids);
        final SanitizerBean bean = bean(3);
        bean.sanitize();
        failing.retainAll(List.of(ids.getLast()));
        bean.sanitize();
        assertAlarm(0, true);

        // Nothing is remembered now, and six are due before the one which still fails.
        add(5, 6).forEach(id -> setChecked(id, LONG_AGO.minusDays(1)));
        limitTo(1);
        for (int run = 0; run < 12; run++) {
            bean.sanitize();
            assertTrue(SanityReport.current().moreUncheckable() || (SanityReport.current().uncheckable() > 0), "run " + run);
        }

        failing.clear();
        mine.set(StandardSetting.SANITY_MAX_PERCENT, "100");
        bean.sanitize();
        bean.sanitize();
        assertAlarm(0, false);
    }

    /** It did not see the ones in front of its place, and one of them still fails. */
    @Test
    void testARunWhichBeginsBehindTheFrontDoesNotEndTheAlarmForMore() {
        final List<Long> ids = add(1, 3);
        failing.addAll(ids.subList(0, 2));
        limitTo(2);
        final SanitizerBean bean = bean(1);
        bean.sanitize();
        failing.remove(ids.getFirst());
        bean.sanitize();
        assertEquals(List.of(ids.get(0), ids.get(1), ids.get(2), ids.get(0)), tried);

        // It came to the end, but had begun behind the front: the alarm stays, and the next run begins at the front.
        assertAlarm(0, true);

        bean.sanitize();
        assertEquals(5, tried.size());
        assertEquals(ids.get(1), tried.getLast());
        assertAlarm(1, false);
    }

    /** Each run has as much to read as its limit allows, and nothing is left behind it: it came to the end. */
    @Test
    void testARunWhoseLimitIsUsedUpByTheLastOneEndsTheAlarmForMore() {
        final SanitizerBean bean = bean(1);
        failing.addAll(add(1, 2));
        bean.sanitize();
        assertAlarm(0, true);
        failing.clear();
        limitTo(1);

        for (int run = 3; run <= 6; run++) {
            bean.sanitize();
            assertEquals(0, SanityReport.current().run().due());
            add(run, 1);
        }

        assertAlarm(0, false);
    }

    /** The limit is used up by the last one of a batch of three, and a fourth is due behind it, which fails: it is not read, and the alarm stays. */
    @Test
    void testARunWhoseLimitIsUsedUpByTheLastOneOfABatchKeepsTheAlarmIfMoreAreDue() {
        final SanitizerBean bean = bean(1);
        final List<Long> ids = add(1, 4);
        failing.addAll(ids);
        bean.sanitize();
        assertAlarm(0, true);
        failing.removeAll(ids.subList(0, 3));
        limitTo(3);
        tried.clear();

        bean.sanitize();

        assertFalse(tried.contains(ids.getLast()), "it is beyond the limit");
        assertEquals(1, SanityReport.current().run().due());
        assertTrue(SanityReport.current().moreUncheckable());
    }

    /** Behind the batch which used up the limit is only one which is remembered, and which the second part checks: nothing is left. */
    @Test
    void testARunWhoseLimitIsUsedUpEndsTheAlarmForMoreIfOnlyARememberedOneIsBehindIt() {
        final SanitizerBean bean = bean(1);
        final Long remembered = add(4, 1).getFirst();
        failing.add(remembered);
        failing.addAll(add(5, 1));
        bean.sanitize();
        assertAlarm(0, true);
        failing.clear();
        setChecked(tried.getLast(), LocalDateTime.now());
        add(1, 3);
        limitTo(6);

        bean.sanitize();

        assertEquals(0, SanityReport.current().run().due());
        assertAlarm(0, false);
    }

    /** Those for which there is no room would stand at the front of every run, and stop it there. */
    @Test
    void testMoreThanThereIsRoomForDoNotHoldUpWhatIsBehindThem() {
        final List<Long> ids = add(1, 8);
        failing.addAll(ids.subList(0, 7));
        final SanitizerBean bean = bean(1);

        bean.sanitize();
        assertEquals(ids.subList(0, 5), tried);
        assertAlarm(0, true);

        tried.clear();
        bean.sanitize();
        assertEquals(List.of(ids.get(5), ids.get(6), ids.get(7), ids.get(0)), tried);
        assertAlarm(1, true);

        tried.clear();
        bean.sanitize();
        assertEquals(ids.get(1), tried.getFirst(), "it came to the end, so it begins at the front again");

        failing.clear();
        bean.sanitize();
        bean.sanitize();
        assertAlarm(0, false);
    }

    /** The place is noted before the check, so the next run doesn't end at the same Data Object. */
    @Test
    void testOneWhichEndsTheRunAndHasNoRoomDoesNotHoldUpWhatIsBehindIt() {
        final List<Long> ids = add(1, 3);
        failing.add(ids.get(0));
        broken.add(ids.get(1));
        final SanitizerBean bean = bean(1);
        assertThrows(LinkageError.class, bean::sanitize);
        assertAlarm(0, true);

        tried.clear();
        bean.sanitize();

        assertEquals(List.of(ids.get(2), ids.get(0)), tried);
        assertAlarm(1, true);
    }

    /** A bug which an object sets off ends the run, and the next one checks what is behind that object before it meets it again. */
    @Test
    void testABugDoesNotKeepTheObjectsBehindItFromTheirCheck() {
        final List<Long> ids = add(1, 5);
        meanwhile.put(ids.get(1), () -> {
            throw new NullPointerException("A bug.");
        });
        final SanitizerBean bean = bean(100);

        assertThrows(NullPointerException.class, bean::sanitize);
        assertEquals(ids.subList(0, 2), tried);
        assertAlarm(1, false);

        assertThrows(NullPointerException.class, bean::sanitize);
        assertEquals(List.of(ids.get(0), ids.get(1), ids.get(2), ids.get(3), ids.get(4), ids.get(1)), tried);
        assertEquals(1, manager().countDue(manager().findDueDate()), "the others are checked");
        assertTrue(SanityReport.current().checkFailed());
    }

    /** The content may be sound behind a damaged index, so the alarm is all there is. */
    @ParameterizedTest
    @ValueSource(strings = {"XX000", "XX001", "XX002", "58030", "58P01"})
    void testOneWhichTheDatabaseCannotReadRaisesTheAlarmAtOnceAndIsNotMarked(final String state) {
        final List<Long> ids = add(1, 2);
        final LocalDateTime checked = checkedOf(ids.getFirst());
        states.put(ids.getFirst(), refusal(state));
        final SanitizerBean bean = bean(100);

        try (LogCapture log = LogCapture.of(SanitizerBean.class)) {
            bean.sanitize();
            assertEquals(2, log.errors().size());
            assertTrue(log.errors().getFirst().contains("internal Id " + ids.getFirst() + ",") && log.errors().getFirst().contains("It said no. (SQL state " + state + ")"), log.errors().getFirst());
            assertTrue(log.errors().getLast().contains("the content of 1 Data Objects"), log.errors().getLast());
        }

        assertAlarm(1, false);
        assertFalse(SanityReport.current().checkFailed());
        assertEquals(1, SanityReport.current().run().checked());
        assertEquals(1, SanityReport.current().run().unresolved());
        assertEquals(0, SanityReport.current().failedTotal());
        assertEquals(checked, checkedOf(ids.getFirst()));
        assertEquals(1, manager().countDue(manager().findDueDate()), "it is not marked as failed, so it is still due");

        states.clear();
        bean.sanitize();
        assertAlarm(0, false);
    }

    /** A timeout, a lock, a lost connection or a full table of connections says nothing about the files of the database. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"57014", "08006", "55P03", "40P01", "40001", "53200", "53300", "58000"})
    void testOneWhichTheDatabaseFailedRaisesTheAlarmTheSecondTime(final String state) {
        final long id = add(1, 1).getFirst();
        final LocalDateTime checked = checkedOf(id);
        states.put(id, refusal(state));
        final SanitizerBean bean = bean(100);

        bean.sanitize();
        assertAlarm(0, false);
        bean.sanitize();
        assertAlarm(1, false);
        assertEquals(0, SanityReport.current().failedTotal());
        assertEquals(checked, checkedOf(id));
        assertEquals(1, manager().countDue(manager().findDueDate()));
    }

    /** With a broken disk that can be all of them, so not each has a line of its own. */
    @Test
    void testARunNamesTheFirstHundredWhichTheDatabaseCannotRead() {
        final List<Long> ids = add(1, 150);
        ids.forEach(id -> states.put(id, refusal("XX001")));

        try (LogCapture log = LogCapture.ofDebug(SanitizerBean.class)) {
            bean(1000).sanitize();

            final List<String> errors = log.errors();
            assertEquals(101, errors.size());
            assertEquals(ids.subList(0, 100), errors.subList(0, 100).stream().map(SanityRunTest::idIn).toList());
            assertTrue(errors.getLast().contains("the content of 150 Data Objects") && errors.getLast().contains("the first 100 "), errors.getLast());
            assertEquals(ids.subList(100, 150), log.debugs().stream().filter(line -> line.startsWith("The database could not read")).map(SanityRunTest::idIn).toList());
        }
        assertEquals(ids, tried, "they don't stop the run");
        assertAlarm(150, false);
    }

    @Test
    void testThoseWhichTheDatabaseCannotReadCountToTheLimit() {
        final List<Long> ids = add(1, 4);
        ids.forEach(id -> states.put(id, refusal("XX001")));
        limitTo(2);

        bean(100).sanitize();

        assertEquals(ids.subList(0, 2), tried);
        assertAlarm(2, false);
    }

    /** The database answers for those which it can't read, so they are not taken for the failures which stop a run, nor for their end. */
    @Test
    void testOneWhichTheDatabaseCannotReadLeavesTheFailuresInARow() {
        final List<Long> ids = add(1, 8);
        failing.addAll(ids);
        failing.remove(ids.get(3));
        states.put(ids.get(3), refusal("XX001"));

        bean(100).sanitize();

        assertEquals(ids.subList(0, 6), tried);
        assertAlarm(1, false);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3, 5})
    void testOneWhichTheDatabaseCannotReadIsToldBesidesOthersWhichFail(final int place) {
        final List<Long> ids = add(1, 6);
        failing.addAll(ids);
        failing.remove(ids.get(place));
        states.put(ids.get(place), refusal("XX001"));
        final SanitizerBean bean = bean(100);
        for (int run = 0; run < 3; run++) {
            bean.sanitize();
            // The last one is behind five failures, which end the first run.
            assertEquals((run == 0) && (place == 5), SanityReport.current().uncheckable() == 0, "run " + run);
        }
        assertAlarm(6, false);

        states.clear();
        bean.sanitize();
        bean.sanitize();
        assertAlarm(5, false);
    }

    /** With a large one in front, which uses up what the run may read, and without. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testOneWhichTheDatabaseCannotReadIsToldWhateverItsAge(final boolean large) {
        final long id = add(1, 1).getFirst();
        states.put(id, refusal("XX001"));
        limitTo(2);
        final SanitizerBean bean = bean(100);
        bean.sanitize();
        assertAlarm(1, false);

        setChecked(id, Utilities.newDate().minusDays(300));
        mine.set(StandardSetting.SANITY_INTERVAL, "1000");
        final long front = large ? addLarge() : id;
        bean.sanitize();
        assertAlarm(1, false);

        states.clear();
        if (large) {
            // Due once more, in front.
            setChecked(front, LONG_AGO.minusYears(1));
        }
        bean.sanitize();
        assertAlarm(0, false);
        assertEquals(id, tried.getLast());
    }

    @Test
    void testTheOldestCheckIsNoneWithoutContent() {
        entityManager.createQuery("delete from DataEntity").executeUpdate();

        assertNull(manager().findOldestCheck());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private static void assertAlarm(final long uncheckable, final boolean more) {
        assertEquals(uncheckable, SanityReport.current().uncheckable());
        assertEquals(more, SanityReport.current().moreUncheckable());
    }

    private SanitizerBean bean(final int room) {
        return new SanitizerBean(manager(), mine, transaction, 3, room);
    }

    private SanityManager manager() {
        return new SanityManager(mine, watched());
    }

    /** One percent of the capacity is this number of Data Objects without content. */
    private void limitTo(final int objects) {
        mine.set(StandardSetting.DATA_MAX_TOTAL_SIZE, String.valueOf(100L * SchemaManager.OBJECT_BYTES * objects));
        mine.set(StandardSetting.SANITY_MAX_PERCENT, "1");
    }

    /** Adds Data Objects without content, each of which was checked a day after the one before it. */
    private List<Long> add(final int from, final int count) {
        entityManager.createNativeQuery("INSERT INTO eds_metadata (external_id, parent_id, circle_id, datatype_id, name, name_lower) "
                        + "SELECT CAST(RANDOM_UUID() AS VARCHAR(36)), 1, 1, (SELECT MAX(id) FROM eds_datatypes), 'run-' || x, 'run-' || x FROM SYSTEM_RANGE(?, ?)")
                .setParameter(1, from).setParameter(2, from + count - 1).executeUpdate();
        entityManager.createNativeQuery("INSERT INTO eds_data (metadata_id, key_id, checksum, sanity_status, sanity_checked) "
                        + "SELECT m.id, 1, ?, 'OK', DATEADD(DAY, x, CAST(? AS TIMESTAMP)) FROM SYSTEM_RANGE(?, ?) JOIN eds_metadata m ON m.name = 'run-' || x ORDER BY x")
                .setParameter(1, checksumOfNothing(HashAlgorithm.SHA_512)).setParameter(2, LONG_AGO)
                .setParameter(3, from).setParameter(4, from + count - 1).executeUpdate();
        final List<Long> ids = entityManager.createQuery("select d.id from DataEntity d where d.metadata.name like 'run-%' order by d.id desc", Long.class)
                .setMaxResults(count).getResultList().reversed();
        assertEquals(count, ids.size());

        return ids;
    }

    /** Adds a Data Object with content, whose check is the longest ago of all. */
    private long addLarge() {
        final ProcessDataResponse added = prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "large", 300_000));
        assertTrue(added.isOk(), added.getReturnMessage());
        final long id = entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", added.getDataId()).getSingleResult().getId();
        setChecked(id, LONG_AGO.minusYears(1));

        return id;
    }

    /** The internal Id which a line of the log names. */
    private static Long idIn(final String line) {
        final String before = "internal Id ";
        final int start = line.indexOf(before) + before.length();

        return Long.valueOf(line.substring(start, line.indexOf(',', start)));
    }

    /** What the database says with the SQL state, which may be none. */
    private static SQLException refusal(final String state) {
        return new SQLException("It said no.", state);
    }

    private LocalDateTime checkedOf(final long id) {
        return entityManager.createQuery("select d.sanityChecked from DataEntity d where d.id = :id", LocalDateTime.class).setParameter("id", id).getSingleResult();
    }

    private void setChecked(final long id, final LocalDateTime checked) {
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.sanityStatus = :status, d.sanityChecked = :checked where d.id = :id")
                .setParameter("status", SanityStatus.OK).setParameter("checked", checked).setParameter("id", id).executeUpdate());
    }

    private void setStatus(final long id, final SanityStatus status) {
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.sanityStatus = :status where d.id = :id")
                .setParameter("status", status).setParameter("id", id).executeUpdate());
    }

    private static String checksumOfNothing(final HashAlgorithm algorithm) {
        try {
            return Checksum.format(algorithm, MessageDigest.getInstance(algorithm.getAlgorithm()).digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An entity manager which notes whose checksum is read, and fails there for the ones which can't be checked. */
    private EntityManager watched() {
        return proxy(EntityManager.class, (method, arguments) -> {
            final Object result = call(entityManager, method, arguments);
            return ("createNamedQuery".equals(method.getName()) && "data.findChecksum".equals(arguments[0])) ? watched((Query) result) : result;
        });
    }

    private Query watched(final Query query) {
        return proxy(Query.class, (method, arguments) -> {
            if ("getSingleResult".equals(method.getName())) {
                read((Long) query.getParameterValue("id"));
            }
            final Object result = call(query, method, arguments);
            return (result == query) ? watched(query) : result;
        });
    }

    private void read(final Long id) {
        // A run which goes round and round must fail the test, and not run on.
        assertTrue(tried.size() < 500, "the run doesn't end");
        tried.add(id);
        meanwhile.getOrDefault(id, () -> { }).run();
        if (failing.contains(id)) {
            transaction.setRollbackOnly();
            throw new IllegalStateException("The read ran into the timeout.");
        }
        final SQLException refusal = states.get(id);
        if (refusal != null) {
            throw new PersistenceException("The database failed.", refusal);
        }
        if (broken.contains(id)) {
            throw new LinkageError("A bug.");
        }
    }

    private interface Answer {
        Object of(Method method, Object[] arguments) throws Throwable;
    }

    private static <T> T proxy(final Class<T> type, final Answer answer) {
        return type.cast(Proxy.newProxyInstance(SanityRunTest.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> answer.of(method, arguments)));
    }

    private static Object call(final Object target, final Method method, final Object[] arguments) throws Throwable {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
