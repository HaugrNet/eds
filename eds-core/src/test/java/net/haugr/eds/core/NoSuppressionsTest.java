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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * <p>The ratchet against suppressions: every place in the Java sources which
 * switches a rule of Sonar, PMD, FindBugs or the IDE off is named, with its
 * reason, in {@code allowed-suppressions.txt}. A new one fails this test, and
 * so does an entry in the file which no longer matches anything, so the file
 * only shrinks. A new case is added to the file only with the owner's
 * approval.</p>
 *
 * <p>The markers are written in two parts in this class, so that the class
 * does not count itself; one test checks that. An exclusion in the pom files
 * is a suppression under another name, so the few which exist are pinned
 * here too.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NoSuppressionsTest {

    private static final String NAME = "Suppress" + "Warnings";
    private static final String ANNOTATION = "@" + NAME;
    private static final String COMMENT_SONAR = "NO" + "SONAR";
    private static final String COMMENT_PMD = "NO" + "PMD";
    private static final String NAME_FINDBUGS = "Suppress" + "FBWarnings";
    private static final String COMMENT_IDE = "no" + "inspection";
    private static final List<String> MARKERS = List.of(COMMENT_SONAR, COMMENT_PMD, NAME_FINDBUGS, COMMENT_IDE);
    private static final String NON_LITERAL = "<non-literal>";
    private static final String RULE_X = "a:X";
    private static final String RULE_Y = "b:Y";
    private static final String CODE = "\nvoid f() { }\n";

    private static final Path ROOT = Path.of("..");
    private static final List<String> MODULES = List.of("eds-api", "eds-core", "eds-quarkus", "eds-testing");
    private static final List<String> SOURCES = List.of("main", "test");
    private static final String ALLOWED = "/allowed-suppressions.txt";
    private static final Path THIS_SOURCE = Path.of("src", "test", "java", "net", "haugr", "eds", "core", "NoSuppressionsTest.java");

    private static final Pattern IGNORE_RULE = Pattern.compile("<sonar\\.issue\\.ignore\\.multicriteria\\.[^.<]+\\.ruleKey>");
    private static final String EXCLUSIONS = "<sonar.exclusions>**/client/**,**/fitnesse/**</sonar.exclusions>";
    private static final List<String> POM_EXCLUSIONS = List.of("sonar.issue.ignore.allfile", "sonar.issue.ignore.block", "sonar.test.exclusions");

    // =========================================================================
    // The sources against the allowed list
    // =========================================================================

    @Test
    void testNoMoreSuppressionsThanAllowed() throws IOException {
        final Map<String, Integer> found = found();
        final Map<String, Integer> allowed = allowed();

        final List<String> more = new ArrayList<>();
        for (final Map.Entry<String, Integer> entry : found.entrySet()) {
            final int count = allowed.getOrDefault(entry.getKey(), 0);
            if (entry.getValue() > count) {
                more.add(entry.getKey() + " is found " + entry.getValue() + " times, allowed " + count);
            }
        }
        assertEquals(List.of(), more, "A suppression which is not in allowed-suppressions.txt (a file which moved or was renamed shows here and as a stale entry)");
    }

    @Test
    void testNoStaleEntryInTheAllowedList() throws IOException {
        final Map<String, Integer> found = found();
        final Map<String, Integer> allowed = allowed();

        final List<String> stale = new ArrayList<>();
        for (final Map.Entry<String, Integer> entry : allowed.entrySet()) {
            final int count = found.getOrDefault(entry.getKey(), 0);
            if (count < entry.getValue()) {
                stale.add(entry.getKey() + " is allowed " + entry.getValue() + " times, found " + count);
            }
        }
        assertEquals(List.of(), stale, "An entry of allowed-suppressions.txt which no longer matches the sources: remove or lower it");
    }

    @Test
    void testThisClassHoldsNoSuppression() throws IOException {
        final Path source = ROOT.resolve("eds-core").resolve(THIS_SOURCE);
        assertLayout();

        assertEquals(List.of(), scan(Files.readString(source, StandardCharsets.UTF_8)));
    }

    // =========================================================================
    // The exclusions of Sonar in the pom files
    // =========================================================================

    @Test
    void testTheOnlyExclusionsOfSonarAreTheKnownOnes() throws IOException {
        final Path rootPom = ROOT.resolve("pom.xml");
        assertLayout();

        final String root = Files.readString(rootPom, StandardCharsets.UTF_8);
        assertEquals(1, IGNORE_RULE.matcher(root).results().count());
        assertTrue(root.contains(EXCLUSIONS));
        for (final String property : POM_EXCLUSIONS) {
            assertFalse(root.contains(property), property);
        }
        for (final String module : MODULES) {
            final Path pom = ROOT.resolve(module).resolve("pom.xml");
            assertTrue(Files.isRegularFile(pom), "The module " + module + " is not beside this module.");
            final String text = Files.readString(pom, StandardCharsets.UTF_8);
            assertFalse(text.contains("sonar.issue.ignore"), module);
            assertFalse(text.contains("sonar.exclusions"), module);
            assertFalse(text.contains("sonar.test.exclusions"), module);
        }
    }

    // =========================================================================
    // The scanner, on text
    // =========================================================================

    @Test
    void testTheScannerCountsTheRulesOfAnAnnotation() {
        assertEquals(List.of(RULE_X), scan(ANNOTATION + "(\"" + RULE_X + "\")" + CODE));
        assertEquals(List.of(RULE_X), scan(ANNOTATION + "(value = \"" + RULE_X + "\")" + CODE));
        assertEquals(List.of(RULE_X, RULE_Y), scan(ANNOTATION + "({ \"" + RULE_X + "\", \"" + RULE_Y + "\" })" + CODE));
        assertEquals(List.of(RULE_X, RULE_Y), scan("    " + ANNOTATION + "({\n        \"" + RULE_X + "\",\n        \"" + RULE_Y + "\"\n    })" + CODE));
        assertEquals(List.of("a(b)"), scan(ANNOTATION + "(\"a(b)\")" + CODE));
        assertEquals(List.of("a\\\"b"), scan(ANNOTATION + "(\"a\\\"b\")" + CODE));
        assertEquals(List.of(RULE_X), scan("@java.lang." + NAME + "(\"" + RULE_X + "\")" + CODE));
    }

    @Test
    void testTheScannerCountsAnAnnotationWithoutLiteral() {
        assertEquals(List.of(NON_LITERAL), scan(ANNOTATION + "(SOME_RULE)" + CODE));
        assertEquals(List.of(NON_LITERAL), scan(ANNOTATION + CODE));
        assertEquals(List.of(RULE_X, NON_LITERAL), scan(ANNOTATION + "({ \"" + RULE_X + "\", SOME_RULE })" + CODE));
    }

    @Test
    void testTheScannerStopsAtTheClosingParenthesis() {
        assertEquals(List.of(RULE_X), scan(ANNOTATION + "(\"" + RULE_X + "\") // it's \"quoted\" ) here" + CODE));
        assertEquals(List.of(RULE_X, RULE_Y), scan(ANNOTATION + "(\"" + RULE_X + "\")" + CODE + ANNOTATION + "(\"" + RULE_Y + "\")" + CODE));
    }

    @Test
    void testTheScannerCountsTheMarkersOfComments() {
        assertEquals(List.of(COMMENT_SONAR), scan("final int x = 1; // " + COMMENT_SONAR + CODE));
        assertEquals(List.of(COMMENT_PMD), scan("final int x = 1; // " + COMMENT_PMD + CODE));
        assertEquals(List.of(COMMENT_IDE), scan("    //" + COMMENT_IDE + " DuplicatedCode" + CODE));
        assertEquals(List.of(NAME_FINDBUGS), scan("@" + NAME_FINDBUGS + "(\"X\")" + CODE));
        assertEquals(List.of(NAME_FINDBUGS), scan("@edu.umd.cs.findbugs.annotations." + NAME_FINDBUGS + "(\"X\")" + CODE));
        assertEquals(List.of(COMMENT_SONAR), scan("final int x = 1; // " + COMMENT_SONAR.toLowerCase(Locale.ROOT) + CODE));
        assertEquals(List.of(RULE_X, COMMENT_SONAR), scan(ANNOTATION + "(\"" + RULE_X + "\") // " + COMMENT_SONAR + CODE));
    }

    @Test
    void testTheScannerFindsNothingInCleanCode() {
        assertEquals(List.of(), scan("final int x = 1; // nothing to see here" + CODE));
        assertEquals(List.of(), scan(""));
    }

    // =========================================================================
    // The scanner
    // =========================================================================

    /**
     * The rules and markers in the given Java source, in order of appearance.
     * An annotation is read to its closing parenthesis, over lines; each
     * string literal in it is a rule, and a part which is not a literal (a
     * constant, or no parentheses) counts as {@code <non-literal>}, so it
     * can not slip past the list.
     */
    static List<String> scan(final String source) {
        final List<String> found = new ArrayList<>();
        int at = source.indexOf(NAME);
        while (at >= 0) {
            found.addAll(rulesOf(source, at + NAME.length()));
            at = source.indexOf(NAME, at + NAME.length());
        }
        final String lower = source.toLowerCase(Locale.ROOT);
        for (final String marker : MARKERS) {
            final String needle = marker.toLowerCase(Locale.ROOT);
            at = lower.indexOf(needle);
            while (at >= 0) {
                found.add(marker);
                at = lower.indexOf(needle, at + needle.length());
            }
        }
        return found;
    }

    private static List<String> rulesOf(final String source, final int afterName) {
        int open = afterName;
        while (open < source.length() && Character.isWhitespace(source.charAt(open))) {
            open++;
        }
        if (open >= source.length() || source.charAt(open) != '(') {
            return List.of(NON_LITERAL);
        }
        return rulesInParentheses(source, open + 1);
    }

    private static List<String> rulesInParentheses(final String source, final int start) {
        final List<String> rules = new ArrayList<>();
        final StringBuilder rest = new StringBuilder();
        int depth = 1;
        int at = start;
        while (depth > 0 && at < source.length()) {
            final char c = source.charAt(at);
            if (c == '"') {
                final int end = endOfLiteral(source, at);
                rules.add(source.substring(at + 1, end));
                at = end;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else {
                rest.append(c);
            }
            at++;
        }
        if (!rest.toString().replaceAll("[\\s{},=]|\\bvalue\\b", "").isEmpty()) {
            rules.add(NON_LITERAL);
        }
        return rules;
    }

    private static int endOfLiteral(final String source, final int start) {
        int at = start + 1;
        while (at < source.length() && source.charAt(at) != '"') {
            if (source.charAt(at) == '\\') {
                at++;
            }
            at++;
        }
        return Math.min(at, source.length());
    }

    // =========================================================================
    // The sources and the list
    // =========================================================================

    /**
     * Skips the test where the sources are not beside the module (no root
     * pom above it), and fails where the root pom is there but a module or a
     * source file of this test is not, so a broken layout can not turn the
     * ratchet off unseen.
     */
    private static void assertLayout() {
        assumeTrue(Files.isRegularFile(ROOT.resolve("pom.xml")), "The root pom is not beside this module.");
        for (final String module : MODULES) {
            assertTrue(Files.isDirectory(ROOT.resolve(module)), "The module " + module + " is not beside this module.");
        }
        assertTrue(Files.isRegularFile(ROOT.resolve("eds-core").resolve(THIS_SOURCE)), "The sources of eds-core are not beside this module.");
    }

    private static Map<String, Integer> found() throws IOException {
        assertLayout();
        final Map<String, Integer> found = new TreeMap<>();
        for (final String module : MODULES) {
            for (final String sources : SOURCES) {
                final Path directory = ROOT.resolve(module).resolve("src").resolve(sources).resolve("java");
                if (Files.isDirectory(directory)) {
                    count(directory, found);
                }
            }
        }
        return found;
    }

    private static void count(final Path directory, final Map<String, Integer> found) throws IOException {
        final List<Path> files;
        try (Stream<Path> walk = Files.walk(directory)) {
            files = walk.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
        for (final Path file : files) {
            final String name = ROOT.relativize(file).toString().replace('\\', '/');
            for (final String rule : scan(Files.readString(file, StandardCharsets.UTF_8))) {
                found.merge(name + "|" + rule, 1, Integer::sum);
            }
        }
    }

    private static Map<String, Integer> allowed() throws IOException {
        final Map<String, Integer> allowed = new TreeMap<>();
        try (InputStream stream = NoSuppressionsTest.class.getResourceAsStream(ALLOWED)) {
            assertNotNull(stream, ALLOWED + " is missing");
            for (final String line : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    final String[] parts = line.split("\t", 4);
                    assertEquals(4, parts.length, "Count, file, rule and reason, tab separated: " + line);
                    assertFalse(parts[3].isBlank(), "A reason is needed: " + line);
                    final int count = Integer.parseInt(parts[0].trim());
                    assertTrue(count > 0, "The count is positive: " + line);
                    assertNull(allowed.put(parts[1] + "|" + parts[2], count), "Twice in the list: " + line);
                }
            }
        }
        return allowed;
    }
}
