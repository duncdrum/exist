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
package org.exist.xmldb;

import org.apache.xmlrpc.XmlRpcException;
import org.apache.xmlrpc.client.XmlRpcClient;
import org.exist.util.Leasable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xml.sax.InputSource;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.XMLResource;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The requests the remote client sends to upload a resource.
 */
class RemoteCollectionUploadTest {

    @TempDir
    private Path dir;

    private final RecordingClient client = new RecordingClient();

    @Test
    void anXmlResourceIsSentAsXml() throws IOException, XMLDBException {
        // large enough to be uploaded rather than sent in one request
        final Path file = Files.writeString(dir.resolve("big.xml"), "<a>" + "<b/>".repeat(200_000) + "</a>");

        store("big.xml", XMLResource.class, file.toFile());

        assertThat(client.requests).containsExactly(
                "uploadCompressed 800007",
                "parseLocalExt [1, /db/big.xml, true, application/xml, true]");
    }

    @Test
    void aShortBinaryResourceIsSentUncompressed() throws IOException, XMLDBException {
        final Path file = Files.writeString(dir.resolve("file.bin"), "not XML");

        store("file.bin", BinaryResource.class, file.toFile());

        assertThat(client.requests).containsExactly(
                "upload 7",
                "parseLocalExt [1, /db/file.bin, true, application/octet-stream, false]");
    }

    @Test
    void anEmptyFileStillGetsAHandle() throws IOException, XMLDBException {
        final Path file = Files.createFile(dir.resolve("empty.bin"));

        store("empty.bin", BinaryResource.class, file.toFile());

        assertThat(client.requests).startsWith("upload 0").hasSize(2);
    }

    @Test
    void aLargeFileIsSentInChunksUnderOneHandle() throws IOException, XMLDBException {
        final Path file = Files.write(dir.resolve("large.bin"), new byte[RemoteCollection.MAX_UPLOAD_CHUNK + 10]);

        store("large.bin", BinaryResource.class, file.toFile());

        assertThat(client.requests).startsWith(
                "uploadCompressed " + RemoteCollection.MAX_UPLOAD_CHUNK,
                "upload 1 10").hasSize(3);
    }

    @Test
    void aStreamIsReadAndClosed() throws XMLDBException {
        final AtomicBoolean closed = new AtomicBoolean();
        final InputStream stream = new FilterInputStream(new ByteArrayInputStream("data".getBytes(UTF_8))) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };

        store("stream.bin", BinaryResource.class, new InputSource(stream));

        assertThat(client.requests).startsWith("upload 4").hasSize(2);
        assertThat(closed).isTrue();
    }

    @Test
    void aStreamThatCannotBeReadIsReported() {
        final InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("broken");
            }
        };

        assertThatThrownBy(() -> store("broken.bin", BinaryResource.class, new InputSource(broken)))
                .isInstanceOf(XMLDBException.class)
                .hasMessageContaining("failed to read resource from <streamunknown>");
    }

    @Test
    void aServerWithoutParseLocalExtGetsParseLocal() throws IOException, XMLDBException {
        final Path file = Files.writeString(dir.resolve("file.bin"), "data");
        client.refusal = "No such handler: parseLocalExt";

        store("file.bin", BinaryResource.class, file.toFile());

        assertThat(client.requests).endsWith("parseLocal [1, /db/file.bin, true, application/octet-stream]");
    }

    @Test
    void anotherRefusalIsReported() throws IOException {
        final Path file = Files.writeString(dir.resolve("file.bin"), "data");
        client.refusal = "disk full";

        assertThatThrownBy(() -> store("file.bin", BinaryResource.class, file.toFile()))
                .isInstanceOf(XMLDBException.class)
                .hasMessageContaining("disk full");
    }

    @Test
    void anXmlStreamIsSentByteForByte() throws XMLDBException {
        final byte[] latin1 = "<?xml version='1.0' encoding='ISO-8859-1'?><a>caf\u00e9</a>".getBytes(ISO_8859_1);

        store("latin1.xml", XMLResource.class, new InputSource(new ByteArrayInputStream(latin1)));

        assertThat(client.uploaded).isEqualTo(latin1);
    }

    @Test
    void anXmlStreamStaysOpenAndCanBeStoredAgain() throws XMLDBException {
        final AtomicBoolean closed = new AtomicBoolean();
        final InputStream stream = new FilterInputStream(new ByteArrayInputStream("<a/>".getBytes(UTF_8))) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        final InputSource source = new InputSource(stream);

        store("once.xml", XMLResource.class, source);
        client.uploaded = null;
        store("twice.xml", XMLResource.class, source);

        assertThat(closed).isFalse();
        assertThat(client.uploaded).asString(UTF_8).isEqualTo("<a/>");
    }

    static Stream<Arguments> contents() {
        return Stream.of(
                arguments(XMLResource.class, "<a/>"),
                arguments(BinaryResource.class, "data".getBytes(UTF_8)),
                arguments(BinaryResource.class, new InputSource(new ByteArrayInputStream("data".getBytes(UTF_8)))));
    }

    /** XML-RPC carries a java.util.Date: the server refuses a serialized Instant. */
    @ParameterizedTest
    @MethodSource("contents")
    <R extends Resource> void creationAndModificationTimesAreSentAsDates(final Class<R> type, final Object content) throws XMLDBException {
        final Instant created = Instant.parse("2001-02-03T04:05:06Z");
        final Instant modified = Instant.parse("2002-03-04T05:06:07Z");
        try (RemoteCollection collection = RemoteCollection.instance(new Leasable<>(client), XmldbURI.ROOT_COLLECTION_URI)) {
            final R resource = collection.createResource("timed", type);
            resource.setContent(content);
            collection.storeResource(resource, created, modified);
        }

        assertThat(client.stored.reversed()).startsWith(Date.from(modified), Date.from(created));
    }

    private <R extends Resource> void store(final String name, final Class<R> type, final Object content) throws XMLDBException {
        try (RemoteCollection collection = RemoteCollection.instance(new Leasable<>(client), XmldbURI.ROOT_COLLECTION_URI)) {
            final R resource = collection.createResource(name, type);
            resource.setContent(content);
            collection.storeResource(resource);
        }
    }

    /** Answers the requests of an upload without a server, and notes them. */
    private static final class RecordingClient extends XmlRpcClient {
        private final List<String> requests = new ArrayList<>();
        private String refusal;
        /** the data of the last uncompressed chunk */
        private byte[] uploaded;
        /** the arguments of the request that stored the resource */
        private List<Object> stored;

        @Override
        public Object execute(final String method, final List params) throws XmlRpcException {
            if ("upload".equals(method)) {
                uploaded = Arrays.copyOf((byte[]) params.get(params.size() - 2), (Integer) params.getLast());
            }
            if (method.startsWith("upload")) {
                // the data is a reused buffer: note the handle, if any, and the length
                requests.add(method + (params.size() == 3 ? " " + params.getFirst() : "") + " " + params.getLast());
                return "1";
            }
            if (method.startsWith("parse") || "storeBinary".equals(method)) {
                stored = new ArrayList<>(params);
            }
            if (method.startsWith("parseLocal")) {
                requests.add(method + " " + params);
                if (refusal != null && "parseLocalExt".equals(method)) {
                    throw new XmlRpcException(refusal);
                }
            }
            return Boolean.TRUE;
        }
    }
}
