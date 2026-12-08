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

import org.apache.xmlrpc.client.XmlRpcClient;
import org.exist.util.Leasable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.XMLResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the remote client sends when it uploads a resource. The server ignores the {@code treatAsXML}
 * argument of {@code parseLocalExt}, so only the request itself shows whether it is right.
 */
class RemoteCollectionUploadTest {

    @TempDir
    private Path dir;

    @Test
    void anXmlResourceIsSentAsXml() throws IOException, XMLDBException {
        // large enough to be uploaded rather than sent in one request
        final Path file = Files.writeString(dir.resolve("big.xml"), "<a>" + "<b/>".repeat(200_000) + "</a>");

        assertThat(treatAsXmlSentFor(XMLResource.class, file)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void aBinaryResourceIsNotSentAsXml() throws IOException, XMLDBException {
        final Path file = Files.writeString(dir.resolve("file.bin"), "not XML");

        assertThat(treatAsXmlSentFor(BinaryResource.class, file)).isEqualTo(Boolean.FALSE);
    }

    private static <R extends Resource> Object treatAsXmlSentFor(final Class<R> type, final Path file) throws XMLDBException {
        final RecordingClient client = new RecordingClient();
        try (RemoteCollection collection = RemoteCollection.instance(new Leasable<>(client), XmldbURI.ROOT_COLLECTION_URI)) {
            final R resource = collection.createResource(file.getFileName().toString(), type);
            resource.setContent(file.toFile());
            collection.storeResource(resource);
        }
        // handle, path, replace, MIME type, treatAsXML
        return client.parseLocalExt.get(4);
    }

    /** Answers the requests of an upload without a server. */
    private static final class RecordingClient extends XmlRpcClient {
        private List<?> parseLocalExt;

        @Override
        public Object execute(final String method, final List params) {
            if ("parseLocalExt".equals(method)) {
                parseLocalExt = List.copyOf(params);
            }
            return method.startsWith("upload") ? "1" : Boolean.TRUE;
        }
    }
}
