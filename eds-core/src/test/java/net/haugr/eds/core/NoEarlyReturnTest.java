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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * <p>The ratchet against a {@code return} in the middle of a method: a method leaves by its last statement, and a
 * condition is an if-else which sets a result, not an early exit (a {@code throw} is allowed). The sources of the
 * production code are parsed with the compiler of the JDK; every {@code return} which is not the last statement of
 * the body of its method counts. Lambdas are left out, as their {@code return} is their own.</p>
 *
 * <p>The code which was written before the rule is named in {@code allowed-early-returns.txt}, with its count per
 * method. A new early return fails this test, and so does an entry in the file which no longer matches (a method
 * which was changed or removed), so the file only shrinks. A new case is added to the file only with the owner's
 * approval. The count is per method name in a file: an overload shares its entry.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NoEarlyReturnTest {

    private static final Path ROOT = Path.of("..");
    private static final List<String> MODULES = List.of("eds-api", "eds-core", "eds-quarkus");
    private static final Path MAIN = Path.of("src", "main", "java");
    private static final String ALLOWED = "/allowed-early-returns.txt";
    private static final String SEPARATOR = "#";
    private static final String UNIT = "string:///Unit.java";
    private static final String COUNT = "count";

    /** The methods of the production sources with a return which is not their last statement, as {@code file#method}. */
    @Test
    void testNoMethodReturnsInTheMiddleExceptTheOnesWhichAreListed() throws IOException {
        final Map<String, Integer> found = scanFiles(sources());
        final Map<String, Integer> allowed = allowed();
        final List<String> more = new ArrayList<>();
        for (final Map.Entry<String, Integer> entry : found.entrySet()) {
            final int permitted = allowed.getOrDefault(entry.getKey(), 0);
            if (entry.getValue() > permitted) {
                more.add(entry.getKey() + ": " + entry.getValue() + " " + COUNT + ", allowed " + permitted);
            }
        }
        assertEquals(List.of(), more, "A method returns in the middle: set a result in an if-else and return it last");

        final List<String> stale = new ArrayList<>();
        for (final Map.Entry<String, Integer> entry : allowed.entrySet()) {
            final int now = found.getOrDefault(entry.getKey(), 0);
            if (now < entry.getValue()) {
                stale.add(entry.getKey() + ": " + now + " " + COUNT + ", listed " + entry.getValue());
            }
        }
        assertEquals(List.of(), stale, "An entry of allowed-early-returns.txt which no longer matches: lower or remove it");
    }

    @Test
    void testAMethodWhichReturnsOnlyLastIsNotCounted() throws IOException {
        assertEquals(Map.of(), scanSource("class A { int f(int x) { int r = 1; if (x > 0) { r = 2; } else { r = 3; } return r; } }"));
    }

    @Test
    void testAReturnInTheMiddleIsCounted() throws IOException {
        assertEquals(Map.of("Unit.java#f", 1), scanSource("class A { int f(int x) { if (x > 0) { return 1; } return 2; } }"));
    }

    @Test
    void testAVoidReturnInTheMiddleIsCounted() throws IOException {
        assertEquals(Map.of("Unit.java#f", 1), scanSource("class A { void f(int x) { if (x > 0) { return; } g(); } void g() { } }"));
    }

    @Test
    void testTheReturnsInTheBranchesOfALastIfAreCounted() throws IOException {
        assertEquals(Map.of("Unit.java#f", 2), scanSource("class A { int f(int x) { if (x > 0) { return 1; } else { return 2; } } }"));
    }

    @Test
    void testAThrowInTheMiddleIsNotCounted() throws IOException {
        assertEquals(Map.of(), scanSource("class A { int f(int x) { if (x > 0) { throw new IllegalStateException(); } return 2; } }"));
    }

    @Test
    void testALambdaKeepsItsOwnReturn() throws IOException {
        assertEquals(Map.of(), scanSource("class A { Runnable f() { final java.util.function.IntUnaryOperator o = x -> { if (x > 0) { return 1; } return 2; };"
                + " return () -> o.applyAsInt(1); } }"));
    }

    @Test
    void testAMethodOfAnInnerClassIsCountedAsItsOwn() throws IOException {
        assertEquals(Map.of("Unit.java#g", 1), scanSource("class A { Object f() { return new Object() { int g(int x) { if (x > 0) { return 1; } return 2; } }; } }"));
    }

    @Test
    void testTheListOfAllowedReturnsHoldsOnlyCountsAndKeys() throws IOException {
        final Map<String, Integer> allowed = allowed();
        assertTrue(allowed.size() > 0, "The list is read");
        for (final Map.Entry<String, Integer> entry : allowed.entrySet()) {
            assertTrue((entry.getValue() > 0) && entry.getKey().contains(SEPARATOR), entry.toString());
        }
    }

    private static List<Path> sources() throws IOException {
        final List<Path> files = new ArrayList<>();
        for (final String module : MODULES) {
            try (Stream<Path> walk = Files.walk(ROOT.resolve(module).resolve(MAIN))) {
                walk.filter(path -> path.toString().endsWith(".java")).sorted().forEach(files::add);
            }
        }
        return files;
    }

    private static Map<String, Integer> scanFiles(final List<Path> files) throws IOException {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            return scan(compiler, manager.getJavaFileObjectsFromPaths(files));
        }
    }

    private static Map<String, Integer> scanSource(final String source) throws IOException {
        final JavaFileObject unit = new SimpleJavaFileObject(URI.create(UNIT), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(final boolean ignoreEncodingErrors) {
                return source;
            }
        };
        return scan(ToolProvider.getSystemJavaCompiler(), List.of(unit));
    }

    private static Map<String, Integer> scan(final JavaCompiler compiler, final Iterable<? extends JavaFileObject> units) throws IOException {
        final JavacTask task = (JavacTask) compiler.getTask(null, null, null, List.of("-proc:none"), null, units);
        final Map<String, Integer> found = new TreeMap<>();
        for (final CompilationUnitTree unit : task.parse()) {
            final String file = nameOf(unit);
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitMethod(final MethodTree method, final Void unused) {
                    if (method.getBody() != null) {
                        final int early = earlyReturns(method);
                        if (early > 0) {
                            found.merge(file + SEPARATOR + method.getName(), early, Integer::sum);
                        }
                    }
                    return super.visitMethod(method, unused);
                }
            }.scan(unit, null);
        }
        return found;
    }

    private static String nameOf(final CompilationUnitTree unit) {
        return unit.getSourceFile().getName().replace('\\', '/').replaceFirst("^(\\.\\./)+", "").replaceFirst("^/+", "");
    }

    /** The returns of the body which are not its last statement; those of a lambda or an inner class are not the method's. */
    private static int earlyReturns(final MethodTree method) {
        final List<ReturnTree> returns = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitReturn(final ReturnTree node, final Void unused) {
                returns.add(node);
                return null;
            }

            @Override
            public Void visitLambdaExpression(final LambdaExpressionTree node, final Void unused) {
                return null;
            }

            @Override
            public Void visitClass(final ClassTree node, final Void unused) {
                return null;
            }
        }.scan(method.getBody(), null);

        final List<? extends StatementTree> statements = method.getBody().getStatements();
        final StatementTree last = statements.isEmpty() ? null : statements.get(statements.size() - 1);
        int early = 0;
        for (final ReturnTree node : returns) {
            if (node != last) {
                early++;
            }
        }
        return early;
    }

    private static Map<String, Integer> allowed() throws IOException {
        final Map<String, Integer> allowed = new TreeMap<>();
        try (InputStream in = NoEarlyReturnTest.class.getResourceAsStream(ALLOWED)) {
            for (final String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    final String[] parts = line.split("\t");
                    allowed.put(parts[1].trim(), Integer.parseInt(parts[0].trim()));
                }
            }
        }
        return allowed;
    }
}
