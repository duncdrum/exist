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

import org.exist.storage.BrokerPool;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.io.AbstractFilterInputStreamCache;
import org.exist.util.io.FileFilterInputStreamCache;
import org.exist.util.io.MemoryMappedFileFilterInputStreamCache;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Base64BinaryValueType;
import org.exist.xquery.value.BinaryValue;
import org.exist.xquery.value.BinaryValueFromFile;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

/**
 * PROBE, not a regression test. S: does the opt-in memory-mapped stream cache leave its temp file behind on
 * Windows, against the default file cache? T: read throughput, mapped against channel reads, and the real
 * BinaryValueFromFile. Nothing is asserted; every observation is a PROBE| line.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class SiblingAndThroughputProbeTest {

    @RegisterExtension
    public static ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @TempDir(deletionStrategy = TempDirDeletionStrategy.IgnoreFailures.class)
    public static Path dir;

    private static void log(final String s) {
        MappedDeletionProbeTest.log(s);
    }

    private static String state(final Path p) {
        try {
            return Files.exists(p) ? "exists, " + (Files.size(p) / (1024 * 1024)) + " MB" : "gone";
        } catch (final IOException e) {
            return "exists, size unreadable: " + e.getMessage();
        }
    }

    private static String afterGc(final Path p) throws InterruptedException {
        for (int i = 1; i <= 10; i++) {
            System.gc();
            Thread.sleep(150);
            try {
                if (!Files.exists(p) || Files.deleteIfExists(p)) {
                    return "gone after gc #" + i;
                }
            } catch (final IOException e) {
                // still locked
            }
        }
        return "still " + state(p) + " after 10 gc";
    }

    private static void write(final AbstractFilterInputStreamCache cache, final int mb) throws IOException {
        final byte[] chunk = new byte[1024 * 1024];
        new Random(5).nextBytes(chunk);
        for (int i = 0; i < mb; i++) {
            cache.write(chunk, 0, chunk.length);
        }
    }

    // ---- S: the sibling ----

    @Test
    @Order(1)
    public void s1MappedCacheSmall() throws Exception {
        final MemoryMappedFileFilterInputStreamCache cache = new MemoryMappedFileFilterInputStreamCache(new ByteArrayInputStream(new byte[0]));
        final Path p = cache.getFilePath();
        cache.write(new byte[1024], 0, 1024);
        log("S1|mapped cache, 1 KB written|file before invalidate: " + state(p));
        cache.invalidate();
        log("S1|after invalidate()|" + state(p));
        if (Files.exists(p)) {
            log("S1|then|" + afterGc(p));
        }
    }

    @Test
    @Order(2)
    public void s2MappedCacheRemapped() throws Exception {
        final MemoryMappedFileFilterInputStreamCache cache = new MemoryMappedFileFilterInputStreamCache(new ByteArrayInputStream(new byte[0]));
        final Path p = cache.getFilePath();
        write(cache, 150);
        log("S2|mapped cache, 150 MB written (remaps twice)|file before invalidate: " + state(p));
        cache.invalidate();
        log("S2|after invalidate()|" + state(p));
        if (Files.exists(p)) {
            log("S2|then|" + afterGc(p));
        }
    }

    @Test
    @Order(3)
    public void s3FileCacheControl() throws Exception {
        final FileFilterInputStreamCache cache = new FileFilterInputStreamCache(new ByteArrayInputStream(new byte[0]));
        final Path p = cache.getFilePath();
        write(cache, 150);
        log("S3|default file cache, 150 MB written|file before invalidate: " + state(p));
        cache.invalidate();
        log("S3|after invalidate()|" + state(p));
        if (Files.exists(p)) {
            log("S3|then|" + afterGc(p));
        }
    }

    // ---- T: throughput ----

    private interface Job {
        long run() throws Exception;
    }

    private static String median(final Job job) throws Exception {
        for (int i = 0; i < 3; i++) {
            job.run();
        }
        final long[] ms = new long[7];
        for (int i = 0; i < ms.length; i++) {
            final long t = System.nanoTime();
            job.run();
            ms[i] = (System.nanoTime() - t) / 1_000_000;
        }
        Arrays.sort(ms);
        return ms[3] + " ms (min " + ms[0] + ", max " + ms[6] + ")";
    }

    private static long viaMap(final Path p, final int chunk) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(p.toFile(), "r"); FileChannel ch = raf.getChannel()) {
            final MappedByteBuffer buf = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
            final byte[] data = new byte[chunk];
            long sum = 0;
            while (buf.hasRemaining()) {
                final int n = Math.min(buf.remaining(), chunk);
                buf.get(data, 0, n);
                sum += data[0] + n;
            }
            return sum;
        }
    }

    private static long viaChannel(final Path p, final int chunk) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(p.toFile(), "r"); FileChannel ch = raf.getChannel()) {
            final byte[] data = new byte[chunk];
            final ByteBuffer bb = ByteBuffer.wrap(data);
            long pos = 0;
            final long size = ch.size();
            long sum = 0;
            while (pos < size) {
                bb.clear();
                final int n = ch.read(bb, pos);
                if (n < 0) {
                    break;
                }
                pos += n;
                sum += data[0] + n;
            }
            return sum;
        }
    }

    private static final class Discard extends OutputStream {
        long count;

        @Override
        public void write(final int b) {
            count++;
        }

        @Override
        public void write(final byte[] b, final int off, final int len) {
            count += len;
        }
    }

    @Test
    @Order(4)
    public void t1Throughput() throws Exception {
        final Path file = dir.resolve("throughput.bin");
        final byte[] block = new byte[1024 * 1024];
        new Random(1).nextBytes(block);
        try (OutputStream os = Files.newOutputStream(file)) {
            for (int i = 0; i < 256; i++) {
                os.write(block);
            }
        }
        log("T0|256 MB file, " + System.getProperty("os.name") + ", java " + System.getProperty("java.version"));
        for (final int chunk : new int[] {4096, 16384, 65536}) {
            log("T1|JDK mapped bulk get, chunk " + chunk + "|" + median(() -> viaMap(file, chunk)));
            log("T1|JDK channel read, chunk " + chunk + "|" + median(() -> viaChannel(file, chunk)));
        }
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final XQueryContext context = new XQueryContext(pool);
        final BinaryValue value = BinaryValueFromFile.getInstance(context, new Base64BinaryValueType(), file);
        log("T2|BinaryValueFromFile.streamBinaryTo (16 KB steps inside)|" + median(() -> {
            final Discard d = new Discard();
            value.streamBinaryTo(d);
            return d.count;
        }));
        log("T2|BinaryValueFromFile.getInputStream().read(byte[64 KB])|" + median(() -> {
            long total = 0;
            final byte[] part = new byte[65536];
            try (InputStream in = value.getInputStream()) {
                int n;
                while ((n = in.read(part)) != -1) {
                    total += n;
                }
            }
            return total;
        }));
        log("T2|BinaryValueFromFile.getInputStream().read() single bytes, first 8 MB|" + median(() -> {
            long total = 0;
            try (InputStream in = value.getInputStream()) {
                for (int i = 0; i < 8 * 1024 * 1024; i++) {
                    total += in.read();
                }
            }
            return total;
        }));
        value.close();
        context.runCleanupTasks();
    }
}
