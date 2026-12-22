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
import org.exist.security.Permission;
import org.exist.util.Leasable;
import org.exist.util.crypto.digest.DigestType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.XMLDBException;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * How the remote client turns the server's description of a resource into a resource object.
 */
class RemoteCollectionResourceTest {

    private static final Instant CREATED = Instant.parse("2001-02-03T04:05:06Z");
    private static final Instant MODIFIED = Instant.parse("2002-03-04T05:06:07Z");

    @Test
    void anXmlResourceCarriesItsMetadata() throws XMLDBException {
        final Map<String, Object> description = description("XMLResource");
        description.put("created", Date.from(CREATED));
        description.put("modified", MODIFIED);
        description.put("mime-type", "application/tei+xml");

        final AbstractRemoteResource resource = (AbstractRemoteResource) resourceFor(description);

        assertThat(resource).isInstanceOf(RemoteXMLResource.class);
        assertThat(resource.getId()).isEqualTo("doc.xml");
        assertThat(resource.getMimeType()).isEqualTo("application/tei+xml");
        assertThat(resource.getCreationTime()).isEqualTo(CREATED);
        assertThat(resource.getLastModificationTime()).isEqualTo(MODIFIED);
        final Permission permissions = resource.getPermissions();
        assertThat(permissions.getOwner().getName()).isEqualTo("alice");
        assertThat(permissions.getGroup().getName()).isEqualTo("staff");
        assertThat(permissions.getMode()).isEqualTo(0640);
    }

    @Test
    void aBinaryResourceCarriesItsBlobAndDigest() throws XMLDBException {
        final Map<String, Object> description = description("BinaryResource");
        description.put("blob-id", new byte[]{1, 2, 3});
        description.put("digest-algorithm", DigestType.BLAKE_256.getCommonNames()[0]);
        description.put("digest", new byte[]{4, 5, 6});

        final RemoteBinaryResource resource = (RemoteBinaryResource) resourceFor(description);

        assertThat(resource.getBlobId().getId()).containsExactly(1, 2, 3);
        assertThat(resource.getContentDigest(DigestType.BLAKE_256).getValue()).containsExactly(4, 5, 6);
    }

    @Test
    void aDescriptionWithoutATypeIsAnXmlResourceWithoutDates() throws XMLDBException {
        final AbstractRemoteResource resource = (AbstractRemoteResource) resourceFor(description(null));

        assertThat(resource).isInstanceOf(RemoteXMLResource.class);
        assertThat(resource.getCreationTime()).isNull();
        assertThat(resource.getLastModificationTime()).isNull();
    }

    static Stream<Arguments> contentLengths() {
        return Stream.of(
                arguments(Map.of("content-length-64bit", 5_000_000_000L), 5_000_000_000L),
                arguments(Map.of("content-length-64bit", "5000000000", "content-length", 7), 5_000_000_000L),
                arguments(Map.of("content-length", 7), 7L),
                arguments(Map.of(), 0L));
    }

    @ParameterizedTest
    @MethodSource("contentLengths")
    void theContentLengthComesFromTheLongestFormSent(final Map<String, Object> sent, final long expected) throws XMLDBException {
        final Map<String, Object> description = description("XMLResource");
        description.putAll(sent);

        assertThat(((AbstractRemoteResource) resourceFor(description)).getContentLength()).isEqualTo(expected);
    }

    @Test
    void aResourceThatDoesNotExistIsNull() throws XMLDBException {
        assertThat(resourceFor(new HashMap<>())).isNull();
    }

    private static Map<String, Object> description(final String type) {
        final Map<String, Object> description = new HashMap<>();
        description.put("name", "/db/doc.xml");
        description.put("owner", "alice");
        description.put("group", "staff");
        description.put("permissions", 0640);
        if (type != null) {
            description.put("type", type);
        }
        return description;
    }

    private static Resource resourceFor(final Map<String, Object> description) throws XMLDBException {
        final XmlRpcClient client = new XmlRpcClient() {
            @Override
            public Object execute(final String method, final List params) {
                return "describeResource".equals(method) ? description : Boolean.TRUE;
            }
        };
        try (RemoteCollection collection = RemoteCollection.instance(new Leasable<>(client), XmldbURI.ROOT_COLLECTION_URI)) {
            return collection.getResource("doc.xml");
        }
    }
}
