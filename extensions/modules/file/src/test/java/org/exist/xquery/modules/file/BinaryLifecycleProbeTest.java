/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */
package org.exist.xquery.modules.file;

import org.exist.source.Source;
import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.XQueryPool;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.CompiledXQuery;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.BinaryValueFromFile;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * PROBE, not a regression test: after a query returns a file-backed binary and the cleanup tasks have run,
 * is the value closed, how many shared references are left, and can it be garbage collected?
 * Platform independent except for the final delete, so it can be run locally.
 */
public class BinaryLifecycleProbeTest {

    @RegisterExtension
    public static ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @TempDir(deletionStrategy = TempDirDeletionStrategy.IgnoreFailures.class)
    public static Path dir;

    private static final String FN = "declare function local:loop($n, $b) { if ($n eq 0) then $b else local:loop($n - 1, $b) };\n"
            + "declare function local:id($x) { $x };\n";

    private static Map<String, String> variants(final String p) {
        final String imp = "import module namespace file = \"http://exist-db.org/xquery/file\";\n" + FN;
        final String rb = "let $b := file:read-binary('" + p + "') return ";
        final Map<String, String> m = new LinkedHashMap<>();
        m.put("V1 plain", imp + rb + "$b");
        m.put("V2 tailrec3 then $b", imp + rb + "(local:loop(3, $b), $b)[2]");
        m.put("V3 loop0", imp + rb + "local:loop(0, $b)");
        m.put("V4 loop3 result", imp + rb + "local:loop(3, $b)");
        m.put("V5 id result", imp + rb + "local:id($b)");
        m.put("V6 id then $b", imp + rb + "(local:id($b), $b)[2]");
        m.put("V7 inline closure", imp + rb + "let $f := function() { $b } return $f()");
        return m;
    }

    private static int refs(final BinaryValueFromFile v) throws Exception {
        final Field f = BinaryValueFromFile.class.getDeclaredField("sharedReferences");
        f.setAccessible(true);
        return f.getInt(v);
    }

    private static String state(final BinaryValueFromFile v) throws Exception {
        return "closed=" + v.isClosed() + ",refs=" + refs(v);
    }

    private WeakReference<BinaryValueFromFile> runOnce(final String label, final String query, final boolean pooled) throws Exception {
        final BrokerPool bp = existEmbeddedServer.getBrokerPool();
        final XQueryPool pool = bp.getXQueryPool();
        final XQuery xquery = bp.getXQueryService();
        final Source source = new StringSource(query);
        try (final DBBroker broker = bp.get(Optional.of(bp.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(bp);
            final CompiledXQuery compiled = xquery.compile(context, source);
            final Sequence results = xquery.execute(broker, compiled, null);
            final Item item = results.itemAt(0);
            if (!(item instanceof BinaryValueFromFile v)) {
                MappedDeletionProbeTest.log("L|" + label + "|pooled=" + pooled + "|result is " + item.getClass().getSimpleName());
                context.runCleanupTasks();
                return null;
            }
            final String before = state(v);
            context.runCleanupTasks();
            final String after = state(v);
            if (pooled) {
                pool.returnCompiledXQuery(source, compiled);
            }
            MappedDeletionProbeTest.log("L|" + label + "|pooled=" + pooled + "|beforeCleanup " + before + "|afterCleanup " + after);
            return new WeakReference<>(v);
        }
    }

    @Test
    public void lifecycle() throws Exception {
        for (final boolean pooled : new boolean[]{false, true}) {
            int i = 0;
            for (final Map.Entry<String, String> e : variants("@@").entrySet()) {
                final Path p = dir.resolve("l" + (pooled ? "p" : "n") + (i++) + ".bin");
                final byte[] data = new byte[1024];
                new Random(2).nextBytes(data);
                Files.write(p, data);
                final String q = e.getValue().replace("@@", p.toAbsolutePath().toString());
                final WeakReference<BinaryValueFromFile> ref = runOnce(e.getKey(), q, pooled);
                String collected = "n/a";
                if (ref != null) {
                    for (int g = 0; g < 5 && ref.get() != null; g++) {
                        System.gc();
                        Thread.sleep(100);
                    }
                    collected = ref.get() == null ? "collected" : "STILL REFERENCED";
                }
                MappedDeletionProbeTest.log("L|" + e.getKey() + "|pooled=" + pooled + "|after 5 gc: " + collected
                        + "|delete=" + MappedDeletionProbeTest.tryDelete(p));
            }
        }
    }

    /** BFS over object fields (org.exist.* and plain collections only) for a strong path from root to target. */
    static String findPathPublic(final Object root, final Object target) throws Exception {
        return findPath(root, target);
    }

    private static String findPath(final Object root, final Object target) throws Exception {
        final IdentityHashMap<Object, String> seen = new IdentityHashMap<>();
        final ArrayDeque<Object> queue = new ArrayDeque<>();
        seen.put(root, root.getClass().getSimpleName());
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 3_000_000) {
            final Object o = queue.poll();
            final String path = seen.get(o);
            final java.util.List<Object[]> kids = new java.util.ArrayList<>();
            final Class<?> c = o.getClass();
            if (c.isArray()) {
                if (!c.getComponentType().isPrimitive()) {
                    int i = 0;
                    for (final Object e : (Object[]) o) {
                        kids.add(new Object[]{"[" + (i++) + "]", e});
                    }
                }
            } else if (o instanceof Collection<?> col && c.getName().startsWith("java.util")) {
                int i = 0;
                for (final Object e : col) {
                    kids.add(new Object[]{"[" + (i++) + "]", e});
                }
            } else if (o instanceof Map<?, ?> m && c.getName().startsWith("java.util")) {
                for (final Map.Entry<?, ?> e : m.entrySet()) {
                    kids.add(new Object[]{"{key}", e.getKey()});
                    kids.add(new Object[]{"{" + e.getKey() + "}", e.getValue()});
                }
            } else if (o instanceof Optional<?> opt) {
                opt.ifPresent(v -> kids.add(new Object[]{".get", v}));
            } else if (c.getName().startsWith("org.exist") || c.getName().startsWith("antlr")) {
                for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                    for (final Field f : k.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                            continue;
                        }
                        try {
                            f.setAccessible(true);
                            final Object v = f.get(o);
                            if (v != null) {
                                kids.add(new Object[]{"." + f.getName() + "(" + k.getSimpleName() + ")", v});
                            }
                        } catch (final Exception ignored) {
                            // inaccessible
                        }
                    }
                }
            }
            for (final Object[] kid : kids) {
                final Object v = kid[1];
                if (v == null || seen.containsKey(v)) {
                    continue;
                }
                final String np = path + kid[0];
                if (v == target) {
                    return np;
                }
                seen.put(v, np);
                queue.add(v);
            }
        }
        return "no path found (visited " + visited + ")";
    }

    @Test
    public void holderPath() throws Exception {
        final BrokerPool bp = existEmbeddedServer.getBrokerPool();
        final XQuery xquery = bp.getXQueryService();
        int i = 0;
        for (final Map.Entry<String, String> e : variants("@@").entrySet()) {
            final Path p = dir.resolve("h" + (i++) + ".bin");
            Files.write(p, new byte[1024]);
            final String q = e.getValue().replace("@@", p.toAbsolutePath().toString());
            try (final DBBroker broker = bp.get(Optional.of(bp.getSecurityManager().getSystemSubject()))) {
                final XQueryContext context = new XQueryContext(bp);
                final CompiledXQuery compiled = xquery.compile(context, new StringSource(q));
                final Sequence results = xquery.execute(broker, compiled, null);
                final Item item = results.itemAt(0);
                context.runCleanupTasks();
                final String path = item instanceof BinaryValueFromFile
                        ? findPath(compiled, item) : "result not BinaryValueFromFile";
                MappedDeletionProbeTest.log("H|" + e.getKey() + "|path from compiled query: " + path);
            }
        }
    }
}
