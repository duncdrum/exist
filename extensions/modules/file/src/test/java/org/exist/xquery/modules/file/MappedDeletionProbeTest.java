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
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.CompiledXQuery;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Random;

/**
 * PROBE, not a regression test: does a memory-mapped file block deletion on Windows, and does
 * BinaryValueFromFile leave such a mapping behind? Nothing is asserted; every observation is printed
 * as a PROBE| line so the CI log carries the answer.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class MappedDeletionProbeTest {

    @RegisterExtension
    public static ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @TempDir(deletionStrategy = TempDirDeletionStrategy.IgnoreFailures.class)
    public static Path dir;

    private static volatile java.nio.MappedByteBuffer held;

    static void log(final String line) {
        System.out.println("PROBE|" + line);
        System.out.flush();
    }

    static String tryDelete(final Path p) {
        try {
            Files.delete(p);
            return "deleted";
        } catch (final IOException e) {
            return "stuck:" + e.getClass().getSimpleName() + ":" + e.getMessage();
        }
    }

    /** Retry delete, forcing GC between attempts; reports the attempt that worked. */
    static String deleteWithGc(final Path p) throws InterruptedException {
        String result = "";
        for (int i = 1; i <= 10; i++) {
            System.gc();
            Thread.sleep(100);
            result = tryDelete(p);
            if (result.equals("deleted")) {
                return "deleted after gc #" + i;
            }
        }
        return "still " + result;
    }

    private static Path newFile(final String name) throws IOException {
        final byte[] data = new byte[1024 * 1024];
        new Random(1).nextBytes(data);
        final Path p = dir.resolve(name);
        Files.write(p, data);
        return p;
    }

    private static void mapAndClose(final Path p, final boolean keepBuffer) throws IOException {
        try (final RandomAccessFile raf = new RandomAccessFile(p.toFile(), "r");
             final FileChannel ch = raf.getChannel()) {
            final java.nio.MappedByteBuffer buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            buf.get(0);
            if (keepBuffer) {
                held = buf;
            }
        }
    }

    private String exec(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final XQuery xquery = pool.getXQueryService();
        final Source source = new StringSource(query);
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(context, source);
            final Sequence results = xquery.execute(broker, compiled, null);
            try {
                final StringBuilder sb = new StringBuilder("items=" + results.getItemCount());
                if (!results.isEmpty()) {
                    final Item first = results.itemAt(0);
                    sb.append(" type=").append(Type.getTypeName(first.getType()));
                    if (first.getType() == Type.BOOLEAN) {
                        sb.append(" value=").append(first.getStringValue());
                    }
                }
                return sb.toString();
            } finally {
                context.runCleanupTasks();
            }
        }
    }

    @Test
    @Order(1)
    public void p0Environment() {
        log("P0|os=" + System.getProperty("os.name") + "|java=" + System.getProperty("java.version")
                + "|tmp=" + dir);
    }

    @Test
    @Order(2)
    public void p1ControlOpenCloseNoMap() throws Exception {
        final Path p = newFile("p1.bin");
        try (final RandomAccessFile raf = new RandomAccessFile(p.toFile(), "r")) {
            raf.read();
        }
        log("P1|control, opened and closed, never mapped|" + tryDelete(p));
    }

    @Test
    @Order(3)
    public void p2MapThenCloseChannel() throws Exception {
        final Path p = newFile("p2.bin");
        mapAndClose(p, false);
        log("P2|mapped, channel+file closed, buffer unreferenced|immediate=" + tryDelete(p));
        if (Files.exists(p)) {
            log("P2|then|" + deleteWithGc(p));
        }
    }

    @Test
    @Order(4)
    public void p3MapKeepBufferReferenced() throws Exception {
        final Path p = newFile("p3.bin");
        mapAndClose(p, true);
        log("P3|mapped, channel closed, buffer still referenced|immediate=" + tryDelete(p));
        if (Files.exists(p)) {
            log("P3|gc while referenced|" + deleteWithGc(p));
            held = null;
            log("P3|gc after reference dropped|" + deleteWithGc(p));
        }
    }

    @Test
    @Order(5)
    public void p4ReadBinaryThenCleanup() throws Exception {
        final Path p = newFile("p4.bin");
        final String q = "import module namespace file = \"http://exist-db.org/xquery/file\"; "
                + "file:read-binary('" + p.toAbsolutePath() + "')";
        log("P4|file:read-binary, cleanup tasks run|" + exec(q));
        log("P4|java delete right after|immediate=" + tryDelete(p));
        if (Files.exists(p)) {
            log("P4|then|" + deleteWithGc(p));
        }
    }

    @Test
    @Order(6)
    public void p5ReadBinaryThenFileDelete() throws Exception {
        final Path p = newFile("p5.bin");
        final String read = "import module namespace file = \"http://exist-db.org/xquery/file\"; "
                + "file:read-binary('" + p.toAbsolutePath() + "')";
        final String delete = "import module namespace file = \"http://exist-db.org/xquery/file\"; "
                + "file:delete('" + p.toAbsolutePath() + "')";
        log("P5|file:read-binary|" + exec(read));
        log("P5|file:delete right after (the user-facing case)|" + exec(delete) + " existsAfter=" + Files.exists(p));
        if (Files.exists(p)) {
            System.gc();
            Thread.sleep(500);
            log("P5|file:delete after gc|" + exec(delete) + " existsAfter=" + Files.exists(p));
        }
    }

    @Test
    @Order(7)
    public void p6ReadBinaryDeleteInSameQuery() throws Exception {
        final Path p = newFile("p6.bin");
        final String q = "import module namespace file = \"http://exist-db.org/xquery/file\"; "
                + "let $b := file:read-binary('" + p.toAbsolutePath() + "') "
                + "return (file:delete('" + p.toAbsolutePath() + "'), $b)";
        log("P6|read-binary and file:delete in one query|" + exec(q) + " existsAfter=" + Files.exists(p));
    }

    @Test
    @Order(8)
    public void p7IssueRepro() throws Exception {
        final String q = "import module namespace file = \"http://exist-db.org/xquery/file\";\n"
                + "let $p := util:system-property('java.io.tmpdir') || '/probe-' || util:uuid() || '.bin'\n"
                + "let $_ := file:serialize-binary(xs:base64Binary('AAAA'), $p)\n"
                + "let $b := file:read-binary($p)\n"
                + "return ($p, file:delete($p))";
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final org.exist.xquery.XQuery xquery = pool.getXQueryService();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            final Sequence r = xquery.execute(broker, xquery.compile(context, new StringSource(q)), null);
            final String path = r.itemAt(0).getStringValue();
            final String deleted = r.itemAt(1).getStringValue();
            context.runCleanupTasks();
            log("P7|issue repro, one query: file:delete returned " + deleted + " existsAfter=" + Files.exists(Path.of(path)));
            if (Files.exists(Path.of(path))) {
                final String later = exec("import module namespace file = \"http://exist-db.org/xquery/file\"; file:delete('" + path + "')");
                log("P7|later query file:delete|" + later + " existsAfter=" + Files.exists(Path.of(path)));
                System.gc();
                Thread.sleep(500);
                final String afterGc = exec("import module namespace file = \"http://exist-db.org/xquery/file\"; file:delete('" + path + "')");
                log("P7|after gc file:delete|" + afterGc + " existsAfter=" + Files.exists(Path.of(path)));
            }
        }
    }
}
