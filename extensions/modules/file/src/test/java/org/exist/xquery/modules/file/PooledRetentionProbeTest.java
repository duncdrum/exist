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
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PROBE, not a regression test: for a set of query shapes, is anything the run produced (the result sequence
 * or its items) still reachable from the pooled compiled query after it was returned to the pool, and by
 * which path? A generic version of "walk the body after a release and fail if an expression still holds
 * a cached result".
 */
public class PooledRetentionProbeTest {

    @RegisterExtension
    public static ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String DOC = "doc('/db/retention-probe.xml')";

    private static Map<String, String> shapes() {
        final Map<String, String> m = new LinkedHashMap<>();
        m.put("S1 path predicate", DOC + "//p[@n]");
        m.put("S2 flwor", "for $p in " + DOC + "//p return $p/@n");
        m.put("S3 inline fn item call", "let $f := function($d) { $d//p[@n] } return $f(" + DOC + ")");
        m.put("S4 recursive fn item", "let $f := function($f, $n) { if ($n eq 0) then " + DOC + "//p[@n] else $f($f, $n - 1) } return $f($f, 3)");
        m.put("S5 static tail recursion", "declare function local:l($n, $s) { if ($n eq 0) then $s else local:l($n - 1, $s) }; local:l(3, " + DOC + "//p[@n])");
        m.put("S6 static non-tail recursion", "declare function local:l($n, $s) { if ($n eq 0) then $s else (local:l($n - 1, $s), $s) }; local:l(2, " + DOC + "//p[@n])");
        m.put("S7 map lookup", "map { 'a': " + DOC + "//p[@n] }?a");
        m.put("S8 fn item via for-each", "for-each(1 to 3, function($i) { " + DOC + "//p[@n = $i] })");
        m.put("S9 fold-left", "fold-left(1 to 3, (), function($a, $i) { ($a, " + DOC + "//p[@n = $i]) })");
        m.put("S10 util:eval cached", "util:eval(\"" + DOC + "//p[@n]\", true())");
        return m;
    }

    private static String describe(final Object o) {
        return o == null ? "null" : o.getClass().getSimpleName();
    }

    @Test
    public void retention() throws Exception {
        final BrokerPool bp = existEmbeddedServer.getBrokerPool();
        final XQueryPool pool = bp.getXQueryPool();
        final XQuery xquery = bp.getXQueryService();
        try (final DBBroker broker = bp.get(Optional.of(bp.getSecurityManager().getSystemSubject()))) {
            xquery.execute(broker, "xmldb:store('/db', 'retention-probe.xml', <t>{ for $i in 1 to 10 return <p n='{ $i }'/> }</t>)", null);
        }
        for (final Map.Entry<String, String> e : shapes().entrySet()) {
            final String label = e.getKey();
            final Source source = new StringSource(e.getValue());
            final List<WeakReference<Object>> refs = new ArrayList<>();
            CompiledXQuery compiled;
            XQueryContext context;
            try (final DBBroker broker = bp.get(Optional.of(bp.getSecurityManager().getSystemSubject()))) {
                context = new XQueryContext(bp);
                compiled = xquery.compile(context, source);
                Sequence results = xquery.execute(broker, compiled, null);
                final String summary = "items=" + results.getItemCount();
                refs.add(new WeakReference<>(results));
                for (int i = 0; i < Math.min(results.getItemCount(), 5); i++) {
                    final Item it = results.itemAt(i);
                    refs.add(new WeakReference<>(it));
                }
                context.runCleanupTasks();
                pool.returnCompiledXQuery(source, compiled);
                results = null;
                MappedDeletionProbeTest.log("R|" + label + "|" + summary);
            } catch (final Exception ex) {
                MappedDeletionProbeTest.log("R|" + label + "|FAILED " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                continue;
            }
            for (int g = 0; g < 5; g++) {
                System.gc();
                Thread.sleep(100);
            }
            int retained = 0;
            Object firstRetained = null;
            for (final WeakReference<Object> r : refs) {
                if (r.get() != null) {
                    retained++;
                    if (firstRetained == null) {
                        firstRetained = r.get();
                    }
                }
            }
            String path = "-";
            if (firstRetained != null) {
                path = describe(firstRetained) + " via " + BinaryLifecycleProbeTest.findPathPublic(compiled, firstRetained);
            }
            MappedDeletionProbeTest.log("R|" + label + "|retained " + retained + " of " + refs.size() + "|" + path);
        }
    }
}
