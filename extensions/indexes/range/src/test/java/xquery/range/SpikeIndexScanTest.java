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
package xquery.range;

import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Spike probe, never for merge (plans/spike-indexscan-design.md, runs R0 and R1): the four shapes of the spike over an
 * indexed collection (Lucene on t, new range on p, @n nowhere) with the optimizer on and off, and over a collection
 * with no index. Mode "correctness" (R0) compares the node ids of the three variants per cell; mode "timing" (R1)
 * times every cell, 3 warm-up and 7 measured iterations, with the A/A control (S3 timed at the start and the end).
 * Output: target/spike-{mode}.txt.
 */
public class SpikeIndexScanTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final int WARMUP = 3;
    private static final int RUNS = 7;

    private static final String SYSTEM = "import module namespace system = 'http://exist-db.org/xquery/system'; "
            + "declare namespace stats = 'http://exist-db.org/xquery/profiling'; ";

    private static final String INDEXED = "<collection xmlns='http://exist-db.org/collection-config/1.0'><index xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
            + "<lucene><text qname='t'/></lucene><range><create qname='p' type='xs:string'/></range></index></collection>";

    /** The shapes of section 4, over the collection $C. */
    private static final Map<String, String> SHAPES = new LinkedHashMap<>();
    static {
        SHAPES.put("S1", "collection($C)//*[ft:query(.//t, 'hit')]");
        SHAPES.put("S2", "collection($C)//div[.//p[. = 'y']]");
        SHAPES.put("S3", "collection($C)//item[@n > 1]");
        SHAPES.put("S4", "let $c := collection($C)//p return $c[. = 'y']");
        // R1b (added 2026-12-04): S1 and S2 written so that the predicate runs per item (exists() is not a path, so the
        // predicate does not take the set-wise route); a preview of decision 22's 2b on today's code
        SHAPES.put("S1x", "collection($C)//*[exists(ft:query(.//t, 'hit'))]");
        SHAPES.put("S2x", "collection($C)//div[exists(.//p[. = 'y'])]");
    }

    /** spike.shapes=S1x,S2x chooses the shapes of a run (default: S1 to S4). */
    private static List<String> shapes() {
        final String chosen = System.getProperty("spike.shapes", "S1,S2,S3,S4");
        return Arrays.asList(chosen.split(","));
    }

    /** A per-item variant has the answer of the shape it rewrites. */
    private static String base(final String shape) {
        return shape.endsWith("x") ? shape.substring(0, shape.length() - 1) : shape;
    }

    /**
     * The oracle: each shape written without a nested predicate (by the ancestor axis or a where clause), run on the
     * collection with no index and the optimizer off. The smoke run of 2026-12-04 showed that the no-index route is
     * no oracle: it cannot answer ft:query (S1), and it drops one of two nested divs on S2 (#6935 without an index).
     */
    private static final Map<String, String> ORACLES = new LinkedHashMap<>();
    static {
        ORACLES.put("S1", "collection($C)//t[contains(., 'hit')]/ancestor::*");
        ORACLES.put("S2", "collection($C)//p[. = 'y']/ancestor::div");
        ORACLES.put("S3", "for $i in collection($C)//item where xs:integer($i/@n) > 1 return $i");
        ORACLES.put("S4", "for $p in collection($C)//p where string($p) = 'y' return $p");
    }

    private static final String[] VARIANTS = variants();

    /** spike.variants=none-on,... chooses the routes of a run (default: all three). */
    private static String[] variants() {
        return System.getProperty("spike.variants", "indexed-on,indexed-off,none-on").split(",");
    }

    /**
     * The node ids of each answer by construction (R0 attempt 3, 2026-12-04: the query oracle's ancestor step is
     * quadratic on the large 10x layout, LocationStep.getAncestors sorts its set on every lookup). Every fifth item
     * matches. Small layout: d{i}.xml holds item 1 (@n 1.1), the outer div 1.2, the inner div 1.2.1 with p at
     * 1.2.1.(2h-1) and t at 1.2.1.(2h), the note 1.3. Large layout: big{d}.xml holds the doc element 1 and item k of
     * the file at 1.k, the rest below it alike. At 1x the query oracle runs too and must give the same set.
     */
    private static Set<String> constructed(final String shape, final String layout, final int items, final int hits) {
        final Set<String> ids = new HashSet<>();
        final boolean small = layout.equals("small");
        final int perFile = small ? 1 : items / 2;
        for (int i = 1; i <= items; i++) {
            final String file = small ? "d" + i + ".xml" : "big" + ((i - 1) / perFile) + ".xml";
            final String item = small ? "1" : "1." + ((i - 1) % perFile + 1);
            final boolean matching = i % 5 == 0;
            switch (shape) {
                case "S1" -> {
                    if (matching) {
                        ids.add(file + "#" + item);
                        ids.add(file + "#" + item + ".2");
                        ids.add(file + "#" + item + ".2.1");
                        if (!small) {
                            ids.add(file + "#1");
                        }
                    }
                }
                case "S2" -> {
                    if (matching) {
                        ids.add(file + "#" + item + ".2");
                        ids.add(file + "#" + item + ".2.1");
                    }
                }
                case "S3" -> {
                    if (i > 1) {
                        ids.add(file + "#" + item);
                    }
                }
                case "S4" -> {
                    if (matching) {
                        for (int h = 1; h <= hits; h++) {
                            ids.add(file + "#" + item + ".2.1." + (2 * h - 1));
                        }
                    }
                }
                default -> throw new IllegalArgumentException(shape);
            }
        }
        return ids;
    }

    /** The size of each answer by construction: every fifth item matches, with hits p and t each. */
    private static long expected(final String shape, final String layout, final int items, final int hits) {
        final long matching = items / 5;
        return switch (shape) {
            case "S1" -> matching * 3 + (layout.equals("large") ? 2 : 0);
            case "S2" -> matching * 2;
            case "S3" -> items - 1;
            case "S4" -> matching * hits;
            default -> -1;
        };
    }

    private static String run(final String optimize, final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final String source = "xquery version '3.1'; " + (optimize == null ? "" : "declare option exist:optimize '" + optimize + "'; ") + query;
            final Sequence seq = xquery.execute(broker, xquery.compile(new XQueryContext(pool), source), null);
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.getItemCount(); i++) {
                sb.append(i == 0 ? "" : " ").append(seq.itemAt(i).getStringValue());
            }
            return sb.toString();
        }
    }

    /** One item: an outer and a nested div holding hits p and t (matching for every fifth item), and an unindexed note. */
    private static String item(final int hits) {
        return "<item n='{$i}'><div><div>{for $h in 1 to " + hits + " return (<p>{if ($i mod 5 = 0) then 'y' else 'n'}</p>,"
                + " <t>{if ($i mod 5 = 0) then 'hit word' else 'miss word'}</t>)}</div></div><note>plain {$i}</note></item>";
    }

    private static void store(final String name, final boolean indexed, final boolean small, final int items, final int hits) throws Exception {
        if (indexed) {
            run(null, "xmldb:create-collection('/db/system', 'config'), xmldb:create-collection('/db/system/config', 'db'), "
                    + "xmldb:create-collection('/db/system/config/db', '" + name + "'), "
                    + "xmldb:store('/db/system/config/db/" + name + "', 'collection.xconf', " + INDEXED + ")");
        }
        run(null, "xmldb:create-collection('/db', '" + name + "')");
        if (small) {
            run(null, "for $i in 1 to " + items + " return xmldb:store('/db/" + name + "', 'd' || $i || '.xml', " + item(hits) + ")[false()]");
        } else {
            for (int d = 0; d < 2; d++) {
                final int from = d * items / 2 + 1;
                final int to = (d + 1) * items / 2;
                // a 10x document has more nodes than the default output-size-limit allows a constructed fragment (setup only)
                run(null, "declare option exist:output-size-limit '-1'; xmldb:store('/db/" + name + "', 'big" + d + ".xml', <doc>{for $i in " + from + " to " + to + " return " + item(hits) + "}</doc>)[false()]");
            }
        }
    }

    /** spike.only=layout:scale:hits restricts storing and querying to one block (a rerun of part of a run). */
    private static boolean inBlock(final String layout, final int scale, final int hits) {
        final String only = System.getProperty("spike.only", "");
        return only.isEmpty() || only.equals(layout + ":" + scale + ":" + hits);
    }

    /** spike.skip=layout:scale:hits:shape:variant,... leaves cells out that did not finish in an earlier attempt. */
    private static boolean skipped(final String layout, final int scale, final int hits, final String shape, final String variant) {
        return Arrays.asList(System.getProperty("spike.skip", "").split(",")).contains(layout + ":" + scale + ":" + hits + ":" + shape + ":" + variant);
    }

    private static String collection(final String layout, final int scale, final int hits, final String variant) {
        return "/db/sp-" + layout + "-" + scale + "x-h" + hits + "-" + (variant.startsWith("indexed") ? "idx" : "none");
    }

    private static String optimizer(final String variant) {
        return variant.endsWith("-on") ? "enable=yes" : "enable=no";
    }

    private static String route(final String optimize, final String query) {
        try {
            run(null, SYSTEM + "system:clear-trace(), system:enable-tracing(true(), false())");
            run(optimize, query);
            final String r = run(null, SYSTEM + "string-join(distinct-values(for $i in system:trace()//stats:index return $i/@type || ':' || $i/@optimization-level), ',')");
            run(null, SYSTEM + "system:enable-tracing(false())");
            return r.isEmpty() ? "-" : r;
        } catch (final Exception e) {
            return "n/a";
        }
    }

    @Test
    void spike() throws Exception {
        final String mode = System.getProperty("spike.mode", "correctness");
        final int[] scales = Arrays.stream(System.getProperty("spike.scales", "1,10").split(",")).mapToInt(Integer::parseInt).toArray();
        final int[] hitsPerCandidate = {1, 10};
        final List<String> out = new ArrayList<>();
        out.add("# mode=" + mode + " java=" + System.getProperty("java.version") + " maxHeap=" + Runtime.getRuntime().maxMemory() / (1024 * 1024) + "MB"
                + " scales=" + Arrays.toString(scales) + " warmup=" + WARMUP + " runs=" + RUNS
                + " only=" + System.getProperty("spike.only", "-") + " skip=" + System.getProperty("spike.skip", "-")
                + " shapes=" + shapes() + " variants=" + Arrays.toString(VARIANTS));
        final Path file = Path.of("target/spike-" + mode + ".txt");

        for (final int scale : scales) {
            for (final int hits : hitsPerCandidate) {
                for (final String layout : new String[] {"small", "large"}) {
                    final boolean small = layout.equals("small");
                    final int items = (small ? 4000 : 40000) * scale;
                    if (!inBlock(layout, scale, hits)) {
                        continue;
                    }
                    for (final boolean indexed : new boolean[] {true, false}) {
                        final long t0 = System.nanoTime();
                        store(collection(layout, scale, hits, indexed ? "indexed-on" : "none-on").substring(4), indexed, small, items, hits);
                        out.add("STORE " + layout + " " + scale + "x h" + hits + " " + (indexed ? "idx" : "none") + " ms=" + (System.nanoTime() - t0) / 1_000_000);
                        Files.write(file, out);
                    }
                }
            }
        }

        if (mode.equals("timing")) {
            // the A/A cell is the first query after the stores: warm the query code first (added 2026-12-04, R1 attempt 1
            // had a noise floor of 22%)
            for (int i = 0; i < 20; i++) {
                run(optimizer("indexed-on"), "count(" + query("S3", collection("small", scales[0], 1, "indexed-on")) + ")");
            }
            out.add(timeCell("AA-start", "small", scales[0], 1, "S3", "indexed-on"));
        }
        for (final int scale : scales) {
            for (final int hits : hitsPerCandidate) {
                for (final String layout : new String[] {"small", "large"}) {
                    if (!inBlock(layout, scale, hits)) {
                        continue;
                    }
                    for (final String shape : shapes()) {
                        if (mode.equals("timing")) {
                            for (final String variant : VARIANTS) {
                                if (skipped(layout, scale, hits, shape, variant)) {
                                    out.add("SKIP " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant);
                                    continue;
                                }
                                out.add(timeCell("CELL", layout, scale, hits, shape, variant));
                            }
                        } else {
                            out.addAll(correctnessCell(layout, scale, hits, shape));
                        }
                        Files.write(file, out);
                    }
                }
            }
        }
        if (mode.equals("timing")) {
            out.add(timeCell("AA-end", "small", scales[0], 1, "S3", "indexed-on"));
        }
        Files.write(file, out);
        System.out.println("SPIKE " + mode + " lines=" + out.size());
    }

    private static String query(final String shape, final String coll) {
        return SHAPES.get(shape).replace("$C", "'" + coll + "'");
    }

    private static Set<String> ids(final String optimize, final String q) throws Exception {
        return ids(optimize, "", q);
    }

    private static Set<String> ids(final String optimize, final String prolog, final String q) throws Exception {
        final String idq = prolog + "string-join(for $n in (" + q + ") return util:document-name($n) || '#' || util:node-id($n), ' ')";
        final String result = run(optimize, idq);
        return new HashSet<>(result.isEmpty() ? List.of() : Arrays.asList(result.split(" ")));
    }

    private static List<String> correctnessCell(final String layout, final int scale, final int hits, final String shape) throws Exception {
        final List<String> lines = new ArrayList<>();
        final Map<String, Set<String>> ids = new LinkedHashMap<>();
        final int items = (layout.equals("small") ? 4000 : 40000) * scale;
        final Set<String> reference = constructed(base(shape), layout, items, hits);
        final long expected = expected(base(shape), layout, items, hits);
        String check = "query oracle not run at " + scale + "x";
        if (scale == 1) {
            final Set<String> query = ids("enable=no", ORACLES.get(base(shape)).replace("$C", "'" + collection(layout, scale, hits, "none-on") + "'"));
            check = query.equals(reference) ? "query oracle SAME" : "query oracle DIFFERS (" + query.size() + ")";
        }
        lines.add("ORACLE " + layout + " " + scale + "x h" + hits + " " + shape + " count=" + reference.size() + " expected=" + expected
                + (reference.size() == expected ? " OK" : " ORACLE-WRONG") + " " + check);
        for (final String variant : VARIANTS) {
            final String q = query(shape, collection(layout, scale, hits, variant));
            if (skipped(layout, scale, hits, shape, variant)) {
                ids.put(variant, Set.of("SKIPPED"));
                lines.add("SKIP " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " (did not finish in an earlier attempt)");
                continue;
            }
            final long t0 = System.nanoTime();
            try {
                // a variant that is quadratic on the large 10x layout must not stop the run: 300 s per query
                ids.put(variant, ids(optimizer(variant), "declare option exist:timeout '300000'; ", q));
            } catch (final Exception e) {
                ids.put(variant, Set.of("ERROR:" + String.valueOf(e.getMessage()).replace('\n', ' ').replace(' ', '_')));
            }
            lines.add("TIME " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " ms=" + (System.nanoTime() - t0) / 1_000_000);
            lines.add("CELL " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " count=" + ids.get(variant).size()
                    + " route=" + route(optimizer(variant), "declare option exist:timeout '300000'; count(" + q + ")"));
        }
        for (final String variant : VARIANTS) {
            if (ids.get(variant).equals(Set.of("SKIPPED"))) {
                lines.add("CMP " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " vs oracle: SKIPPED");
                continue;
            }
            final Set<String> missing = new HashSet<>(reference);
            missing.removeAll(ids.get(variant));
            final Set<String> extra = new HashSet<>(ids.get(variant));
            extra.removeAll(reference);
            lines.add("CMP " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " vs oracle: "
                    + (missing.isEmpty() && extra.isEmpty() ? "SAME" : "DIFF missing=" + missing.size() + " extra=" + extra.size()
                    + " e.g. missing=" + missing.stream().sorted().limit(3).toList() + " extra=" + extra.stream().sorted().limit(3).toList()));
        }
        return lines;
    }

    private static String timeCell(final String tag, final String layout, final int scale, final int hits, final String shape, final String variant) throws Exception {
        final String q = "count(" + query(shape, collection(layout, scale, hits, variant)) + ")";
        final String optimize = optimizer(variant);
        // garbage of the cells before does not land in this one (protocol change of 2026-12-04, Duncan); the cell's own
        // collections are still measured. The GC log (-Xlog:gc) of the run ties a slow iteration to a pause or not.
        System.gc();
        Thread.sleep(200);
        final long[] times = new long[RUNS];
        String count;
        try {
            count = run(optimize, q);
            for (int i = 0; i < WARMUP; i++) {
                run(optimize, q);
            }
            for (int i = 0; i < RUNS; i++) {
                final long t0 = System.nanoTime();
                run(optimize, q);
                times[i] = System.nanoTime() - t0;
            }
        } catch (final Exception e) {
            count = "ERROR " + String.valueOf(e.getMessage()).replace('\n', ' ');
        }
        Arrays.sort(times);
        return tag + " " + layout + " " + scale + "x h" + hits + " " + shape + " " + variant + " count=" + count
                + " median_ms=" + times[RUNS / 2] / 1_000_000.0 + " min_ms=" + times[0] / 1_000_000.0 + " max_ms=" + times[RUNS - 1] / 1_000_000.0
                + " spread=" + (times[0] == 0 ? "n/a" : String.format(java.util.Locale.ROOT, "%.2f", (double) times[RUNS - 1] / times[0]));
    }
}
