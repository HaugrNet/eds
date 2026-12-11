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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * <p>The ratchet against suppressions: every place in the Java sources which
 * switches a rule of Sonar, PMD, FindBugs or the IDE off is named, with its
 * reason, in {@code allowed-suppressions.txt}. A new one fails this test, and
 * so does an entry in the file which no longer matches anything, so the file
 * only shrinks. A new case is added to the file only with the owner's
 * approval.</p>
 *
 * <p>The markers are written in two parts in this class, so that the class
 * does not count itself; one test checks that. The list counts per file and
 * rule, not per site: a marker can move inside its file unseen, and the
 * reasons are those of the file. An exclusion in the pom files is a
 * suppression under another name, so every {@code sonar.*} setting of the
 * poms is pinned here, name and value, read from the parsed XML (a comment
 * does not count). The sources of Rune (TypeScript) and Tolk (Go) hold no
 * suppression marker at all, and this test fails on one.</p>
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

    private static final String SONAR_PREFIX = "sonar.";
    private static final String COVERAGE_EXCLUSIONS = "sonar.coverage.exclusions=**/*";
    private static final String EXCLUSIONS = "sonar.exclusions=**/client/**,**/fitnesse/**";
    private static final String RULE_KEY = "sonar.issue.ignore.multicriteria.e1.ruleKey=xml:S2068";
    private static final String RESOURCE_KEY = "sonar.issue.ignore.multicriteria.e1.resourceKey=**/pom.xml";
    /** Every sonar.* setting the root pom may hold, as name=value, in the order of {@link #sonarSettings}. The modules may hold none. */
    private static final List<String> ROOT_SONAR = List.of(
        "sonar.coverage.jacoco.xmlReportPaths=${eds.jacoco.dir}/jacoco.xml",
        EXCLUSIONS,
        RESOURCE_KEY,
        RULE_KEY,
        "sonar.issue.ignore.multicriteria=e1",
        "sonar.java.coveragePlugin=jacoco",
        "sonar.projectName=Encrypted Data Share");
    private static final String POM_OPEN = "<project><properties>";
    private static final String POM_CLOSE = "</properties></project>";

    /** The sources of Rune and Tolk, below the root. */
    private static final Set<String> OUTPUT_FOLDERS = Set.of("dist", "build", "target", "generated");
    /** Rune's folder src/api is made by the OpenAPI generator at each build (git-ignored) and carries its own markers. */
    private static final Set<String> RUNE_NOT_OURS = Set.of("dist", "build", "target", "generated", "src/api");
    private static final Map<String, Set<String>> FOREIGN_SOURCES = Map.of(
        "eds-quarkus/src/main/webui", RUNE_NOT_OURS,
        "eds-cli", Set.of("vendor", "dist", "build", "target", "generated"));
    private static final Set<String> FOREIGN_SUFFIXES = Set.of(".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs", ".go");
    /** Folders which are not ours at any depth. */
    private static final Set<String> NOT_OURS_ANYWHERE = Set.of("node_modules", ".git");
    private static final String ESLINT = "es" + "lint-dis" + "able";
    private static final String TS_IGNORE = "@ts-" + "ignore";
    private static final String TS_EXPECT = "@ts-expect-" + "error";
    private static final String TS_NOCHECK = "@ts-no" + "check";
    private static final String NO_LINT = "//no" + "lint";
    private static final String NO_SEMGREP = "// no" + "semgrep";
    private static final String LINT_IGNORE = "//lint:" + "ignore";
    private static final String HASH_NOSEC = "#no" + "sec";
    private static final String SONAR_LOWER = COMMENT_SONAR.toLowerCase(Locale.ROOT);
    private static final String TS_IGNORE_LINE = "// " + TS_IGNORE + "\n";
    private static final Pattern FOREIGN_MARKER = Pattern.compile(ESLINT + "|" + TS_IGNORE + "|" + TS_EXPECT + "|" + TS_NOCHECK + "|"
        + "//\\s*no" + "lint|//\\s*no" + "semgrep|//\\s*lint:" + "ignore|" + HASH_NOSEC + "|" + COMMENT_SONAR, Pattern.CASE_INSENSITIVE);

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
    void testTheOnlySonarSettingsAreTheKnownOnes() throws IOException {
        assertLayout();

        assertEquals(ROOT_SONAR, sonarSettings(Files.readAllBytes(ROOT.resolve("pom.xml"))), "The sonar.* settings of the root pom");
        for (final String module : MODULES) {
            final Path pom = ROOT.resolve(module).resolve("pom.xml");
            assertTrue(Files.isRegularFile(pom), "The module " + module + " is not beside this module.");
            assertEquals(List.of(), sonarSettings(Files.readAllBytes(pom)), "The sonar.* settings of the pom of " + module);
        }
    }

    @Test
    void testThePomOfTheCommandLineModuleHoldsNoSettingOfSonar() throws IOException {
        assertLayout();
        final Path pom = ROOT.resolve("eds-cli").resolve("pom.xml");
        assertTrue(Files.isRegularFile(pom), "The module eds-cli is not beside this module.");

        assertEquals(List.of(), sonarSettings(Files.readAllBytes(pom)));
    }

    @Test
    void testAWiderIgnoreRuleOrFileIsRefused() {
        assertEquals(ROOT_SONAR, sonarSettings(rootPom(ROOT_SONAR)));
        assertNotEquals(ROOT_SONAR, sonarSettings(rootPom(replace(RULE_KEY, "sonar.issue.ignore.multicriteria.e1.ruleKey=*"))));
        assertNotEquals(ROOT_SONAR, sonarSettings(rootPom(replace(RESOURCE_KEY, "sonar.issue.ignore.multicriteria.e1.resourceKey=**/*"))));
    }

    @Test
    void testAnotherExclusionPropertyIsRefused() {
        final List<String> more = new ArrayList<>(ROOT_SONAR);
        more.add(COVERAGE_EXCLUSIONS);
        assertNotEquals(ROOT_SONAR, sonarSettings(rootPom(more)));
        assertNotEquals(ROOT_SONAR, sonarSettings(rootPom(replace(EXCLUSIONS, "sonar.exclusions=**/*"))));
        assertNotEquals(ROOT_SONAR, sonarSettings(rootPom(replace("sonar.issue.ignore.multicriteria=e1", "sonar.issue.ignore.multicriteria=e1,e2"))));
    }

    @Test
    void testAnExclusionInACommentDoesNotCount() {
        final byte[] commented = (POM_OPEN + "<!-- <sonar.coverage.exclusions>**/*</sonar.coverage.exclusions> -->" + settingsAsXml(ROOT_SONAR) + POM_CLOSE)
            .getBytes(StandardCharsets.UTF_8);
        assertEquals(ROOT_SONAR, sonarSettings(commented));

        final List<String> withoutExclusions = new ArrayList<>(ROOT_SONAR);
        withoutExclusions.remove(EXCLUSIONS);
        final byte[] moved = (POM_OPEN + "<!-- <sonar.exclusions>**/client/**,**/fitnesse/**</sonar.exclusions> -->" + settingsAsXml(withoutExclusions) + POM_CLOSE)
            .getBytes(StandardCharsets.UTF_8);
        assertNotEquals(ROOT_SONAR, sonarSettings(moved), "The exclusion in a comment is not set, so the pom does not hold what is pinned");
    }

    @Test
    void testASonarSettingOutsideThePropertiesIsFound() {
        final byte[] xml = ("<project><build><plugins><plugin><configuration><sonar.skip>true</sonar.skip></configuration></plugin></plugins></build></project>")
            .getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of("sonar.skip=true"), sonarSettings(xml));
    }

    // =========================================================================
    // Rune and Tolk
    // =========================================================================

    @Test
    void testRuneAndTolkHoldNoSuppressionMarker() throws IOException {
        assertLayout();
        final List<String> found = new ArrayList<>();
        for (final Map.Entry<String, Set<String>> source : FOREIGN_SOURCES.entrySet()) {
            final Path directory = ROOT.resolve(source.getKey());
            assertTrue(Files.isDirectory(directory), "The sources of " + source.getKey() + " are not beside this module.");
            found.addAll(foreignMarkers(directory, source.getValue()));
        }
        assertEquals(List.of(), found, "A suppression marker in Rune or Tolk (none is allowed there)");
    }

    @Test
    void testTheForeignScannerFindsTheMarkers(@TempDir final Path temp) throws IOException {
        write(temp.resolve("src/a.ts"), "const x = 1; // " + ESLINT + "-next-line\n");
        write(temp.resolve("src/b.tsx"), TS_IGNORE_LINE);
        write(temp.resolve("src/c.js"), "/* " + TS_EXPECT + " */\n");
        write(temp.resolve("internal/d.go"), "x := 1 " + NO_LINT + ":errcheck\n");
        write(temp.resolve("internal/e.go"), "x := 1 " + NO_SEMGREP + ": rule\n");
        write(temp.resolve("internal/f.go"), "x := 1 // " + SONAR_LOWER + "\n");
        write(temp.resolve("internal/g.go"), "x := 1 // " + HASH_NOSEC + "\n");
        write(temp.resolve("internal/h.go"), LINT_IGNORE + " SA1000 reason\n");
        write(temp.resolve("src/i.ts"), "// " + TS_NOCHECK + "\n");
        write(temp.resolve("src/clean.ts"), "const x = 1; // nothing to see here\n");
        write(temp.resolve("src/notes.md"), "// " + TS_IGNORE + " is a word in a document\n");

        assertEquals(List.of("internal/d.go: " + NO_LINT, "internal/e.go: " + NO_SEMGREP, "internal/f.go: " + SONAR_LOWER,
            "internal/g.go: " + HASH_NOSEC, "internal/h.go: " + LINT_IGNORE,
            "src/a.ts: " + ESLINT, "src/b.tsx: " + TS_IGNORE, "src/c.js: " + TS_EXPECT, "src/i.ts: " + TS_NOCHECK),
            foreignMarkers(temp, Set.of()));
    }

    @Test
    void testTheForeignScannerDoesNotFollowLinks(@TempDir final Path temp) throws IOException {
        Files.createDirectories(temp.resolve("src/real"));
        try {
            Files.createSymbolicLink(temp.resolve("src/folder.ts"), temp.resolve("src/real"));
            Files.createSymbolicLink(temp.resolve("src/broken.go"), temp.resolve("src/missing"));
        } catch (UnsupportedOperationException | IOException e) {
            abort("No symbolic links here: " + e.getMessage());
        }
        write(temp.resolve("src/real/x.ts"), TS_IGNORE_LINE);

        assertEquals(List.of("src/real/x.ts: " + TS_IGNORE), foreignMarkers(temp, Set.of()));
    }

    @Test
    void testTheForeignScannerSkipsTheFoldersWhichAreNotOurs(@TempDir final Path temp) throws IOException {
        for (final String folder : NOT_OURS_ANYWHERE) {
            write(temp.resolve(folder).resolve("x.ts"), TS_IGNORE_LINE);
            write(temp.resolve("src").resolve(folder).resolve("y.go"), TS_IGNORE_LINE);
        }
        for (final String folder : OUTPUT_FOLDERS) {
            write(temp.resolve(folder).resolve("x.ts"), TS_IGNORE_LINE);
        }

        assertEquals(List.of(), foreignMarkers(temp, OUTPUT_FOLDERS));
    }

    @Test
    void testAMarkerInANestedFolderNamedBuildIsReported(@TempDir final Path temp) throws IOException {
        write(temp.resolve("internal/build/v.go"), "x := 1 // " + HASH_NOSEC + "\n");
        write(temp.resolve("internal/vendor/w.go"), "x := 1 // " + HASH_NOSEC + "\n");
        write(temp.resolve("vendor/z.go"), "x := 1 // " + HASH_NOSEC + "\n");
        write(temp.resolve("build/z.go"), "x := 1 // " + HASH_NOSEC + "\n");

        assertEquals(List.of("internal/build/v.go: " + HASH_NOSEC, "internal/vendor/w.go: " + HASH_NOSEC), foreignMarkers(temp, Set.of("vendor", "build")));
    }

    @Test
    void testTheGeneratedClientIsSkippedByItsPathAndASiblingIsNot(@TempDir final Path temp) throws IOException {
        write(temp.resolve("src/api/apis/A.ts"), TS_IGNORE_LINE);
        write(temp.resolve("src/other/B.ts"), TS_IGNORE_LINE);
        write(temp.resolve("deeper/src/api/C.ts"), TS_IGNORE_LINE);

        assertEquals(List.of("deeper/src/api/C.ts: " + TS_IGNORE, "src/other/B.ts: " + TS_IGNORE), foreignMarkers(temp, RUNE_NOT_OURS));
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
    // The poms and the sources of Rune and Tolk
    // =========================================================================

    /**
     * Every element of the pom whose name starts with {@code sonar.}, as
     * {@code name=value}, sorted. The XML is parsed, so a comment does not
     * count, and the element is found wherever it is.
     */
    static List<String> sonarSettings(final byte[] pom) {
        try {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            final NodeList elements = factory.newDocumentBuilder().parse(new ByteArrayInputStream(pom)).getElementsByTagName("*");
            final List<String> settings = new ArrayList<>();
            for (int i = 0; i < elements.getLength(); i++) {
                final Element element = (Element) elements.item(i);
                if (element.getTagName().startsWith(SONAR_PREFIX)) {
                    settings.add(element.getTagName() + "=" + element.getTextContent().trim());
                }
            }
            settings.sort(Comparator.naturalOrder());
            return settings;
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalStateException("The pom can not be read: " + e.getMessage(), e);
        }
    }

    /** The {@code name=value} settings as the elements of a pom. */
    private static String settingsAsXml(final List<String> settings) {
        final StringBuilder xml = new StringBuilder();
        for (final String setting : settings) {
            final int at = setting.indexOf('=');
            final String name = setting.substring(0, at);
            xml.append('<').append(name).append('>').append(setting.substring(at + 1)).append("</").append(name).append('>');
        }
        return xml.toString();
    }

    private static byte[] rootPom(final List<String> settings) {
        return (POM_OPEN + settingsAsXml(settings) + POM_CLOSE).getBytes(StandardCharsets.UTF_8);
    }

    /** The pinned settings with one of them changed (the old one must be there, so a test can not mutate nothing). */
    private static List<String> replace(final String from, final String to) {
        assertTrue(ROOT_SONAR.contains(from), from);
        final List<String> changed = new ArrayList<>(ROOT_SONAR);
        changed.set(changed.indexOf(from), to);
        return changed;
    }

    /**
     * The suppression markers in the sources of Rune and Tolk below the
     * directory, as {@code path: marker}, sorted. node_modules is not entered at
     * any depth; the other folders which are not ours (vendor, build output, the
     * generated src/api) only at the path which is named, from the directory, so a real folder of the
     * same name deeper down is scanned. Links are skipped.
     */
    static List<String> foreignMarkers(final Path directory, final Set<String> skippedBelowRoot) throws IOException {
        final MarkerWalk walk = new MarkerWalk(directory, skippedBelowRoot);
        Files.walkFileTree(directory, walk);
        return walk.sorted();
    }

    /** The walk of {@link #foreignMarkers}: it skips what is not ours, ignores links and collects {@code path: marker}. */
    private static final class MarkerWalk extends SimpleFileVisitor<Path> {
        private final Path directory;
        private final Set<String> skippedBelowRoot;
        private final List<String> found = new ArrayList<>();

        MarkerWalk(final Path directory, final Set<String> skippedBelowRoot) {
            this.directory = directory;
            this.skippedBelowRoot = skippedBelowRoot;
        }

        @Override
        public FileVisitResult preVisitDirectory(final Path dir, final BasicFileAttributes attributes) {
            final boolean skip = !dir.equals(directory)
                && (NOT_OURS_ANYWHERE.contains(nameOf(dir)) || skippedBelowRoot.contains(directory.relativize(dir).toString().replace('\\', '/')));
            return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(final Path file, final BasicFileAttributes attributes) throws IOException {
            final String name = nameOf(file);
            if (attributes.isRegularFile() && isForeignSource(name)) {
                final Matcher matcher = FOREIGN_MARKER.matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
                while (matcher.find()) {
                    found.add(directory.relativize(file).toString().replace('\\', '/') + ": " + matcher.group().toLowerCase(Locale.ROOT));
                }
            }
            return FileVisitResult.CONTINUE;
        }

        List<String> sorted() {
            found.sort(Comparator.naturalOrder());
            return found;
        }
    }

    private static boolean isForeignSource(final String name) {
        return FOREIGN_SUFFIXES.stream().anyMatch(name::endsWith);
    }

    private static String nameOf(final Path path) {
        final Path name = path.getFileName();
        return name == null ? "" : name.toString();
    }

    private static void write(final Path file, final String text) throws IOException {
        final Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, text, StandardCharsets.UTF_8);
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
