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
package org.exist.xmlrpc;

import org.exist.security.Submission;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.io.ContentFilePool;
import org.exist.util.io.TemporaryFileManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A stylesheet needs the permission to submit one, on every way a result can be fetched: where the request which
 * fetches a result names the stylesheet, or has the server apply the one the document names, a user who may not
 * submit one is refused, and the same request without either is not affected. Java, because this is about what
 * the transport lets through; {@link XmlRpcSubmissionTest} covers the documents and the other submissions.
 */
class XmlRpcResultPathsSubmissionTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String COLLECTION = "/db/test-xmlrpc-result-paths";
    private static final String DOCUMENT = COLLECTION + "/r.xml";
    private static final String QUERY = "doc('" + DOCUMENT + "')/r";

    /** One way to fetch a node from the server, given the request parameters. */
    @FunctionalInterface
    private interface Fetch {
        void with(RpcConnection connection, Map<String, Object> parameters) throws Exception;
    }

    private record Path(String name, Fetch fetch) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final Path[] PATHS = {
            new Path("query", (c, p) -> c.query(QUERY.getBytes(StandardCharsets.UTF_8), 10, 1, p)),
            new Path("query, a string", (c, p) -> c.query(QUERY, 10, 1, p)),
            new Path("retrieve a result", (c, p) -> c.retrieve(c.executeQuery(QUERY, new HashMap<>()), 0, p)),
            new Path("retrieve all of a result", (c, p) -> c.retrieveAll(c.executeQuery(QUERY, new HashMap<>()), p)),
            new Path("retrieve the first chunk of a result", (c, p) -> c.retrieveFirstChunk(c.executeQuery(QUERY, new HashMap<>()), 0, p)),
            new Path("retrieve the first chunk of all", (c, p) -> c.retrieveAllFirstChunk(c.executeQuery(QUERY, new HashMap<>()), p)),
            new Path("retrieve a node", (c, p) -> c.retrieve(DOCUMENT, "1", p)),
            new Path("retrieve the first chunk of a node", (c, p) -> c.retrieveFirstChunk(DOCUMENT, "1", p)),
            new Path("get a document", (c, p) -> c.getDocument(DOCUMENT, p)),
    };

    private static Stream<Path> paths() {
        return Stream.of(PATHS);
    }

    @BeforeAll
    static void setup() throws Exception {
        final org.exist.util.Configuration configuration = existEmbeddedServer.getBrokerPool().getConfiguration();
        configuration.setProperty(Submission.PROPERTY_XQUERY_SUBMISSION, Submission.ENABLED);
        configuration.setProperty(Submission.PROPERTY_XUPDATE_SUBMISSION, Submission.ENABLED);
        configuration.setProperty(Submission.PROPERTY_XSL_SUBMISSION, Submission.ENABLED);

        connection("admin", Submission.ENABLED).executeQuery(
                "let $c := xmldb:create-collection('/db', 'test-xmlrpc-result-paths') return ("
                        + "sm:chmod(xs:anyURI($c), 'rwxrwxrwx'), "
                        + "sm:chmod(xs:anyURI(xmldb:store($c, 'r.xml', <r/>)), 'rw-rw-rw-'), "
                        + "sm:chmod(xs:anyURI(xmldb:store($c, 's.xsl', <xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='1.0'>"
                        + "<xsl:template match='/'><transformed/></xsl:template></xsl:stylesheet>)), 'rw-r--r--'))",
                new HashMap<>());
    }

    private static RpcConnection connection(final String user, final Submission xslSubmission) throws Exception {
        final XmldbRequestProcessorFactory factory = new XmldbRequestProcessorFactory("exist", true, Submission.ENABLED, Submission.ENABLED, xslSubmission);
        final org.exist.storage.BrokerPool brokerPool = existEmbeddedServer.getBrokerPool();
        final ContentFilePool filePool = new ContentFilePool(TemporaryFileManager.getInstance(), brokerPool.getId(), brokerPool.getConfiguration());
        return new RpcConnection(factory, filePool, factory.authenticate(user, "admin".equals(user) ? "" : user));
    }

    private static Map<String, Object> naming() {
        final Map<String, Object> parameters = new HashMap<>();
        parameters.put("stylesheet", COLLECTION + "/s.xsl");
        return parameters;
    }

    private static Map<String, Object> processingInstruction() {
        final Map<String, Object> parameters = new HashMap<>();
        parameters.put("process-xsl-pi", "yes");
        return parameters;
    }

    @ParameterizedTest(name = "a guest naming a stylesheet: {0}")
    @MethodSource("paths")
    void guestMayNotNameAStylesheet(final Path path) throws Exception {
        final RpcConnection guest = connection("guest", Submission.AUTHENTICATED);

        assertThatThrownBy(() -> path.fetch().with(guest, naming()))
                .hasStackTraceContaining("not allowed to submit a stylesheet");
    }

    @ParameterizedTest(name = "a guest having the server apply the document's own: {0}")
    @MethodSource("paths")
    void guestMayNotProcessTheStylesheetOfADocument(final Path path) throws Exception {
        final RpcConnection guest = connection("guest", Submission.AUTHENTICATED);

        assertThatThrownBy(() -> path.fetch().with(guest, processingInstruction()))
                .hasStackTraceContaining("not allowed to submit a stylesheet");
    }

    @ParameterizedTest(name = "a user who may submit one: {0}")
    @MethodSource("paths")
    void authenticatedUserMay(final Path path) throws Exception {
        final RpcConnection admin = connection("admin", Submission.AUTHENTICATED);

        assertThatCode(() -> path.fetch().with(admin, naming())).doesNotThrowAnyException();
        assertThatCode(() -> path.fetch().with(admin, processingInstruction())).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "a guest asking for neither is not affected: {0}")
    @MethodSource("paths")
    void withoutAStylesheetNothingChanges(final Path path) throws Exception {
        final RpcConnection guest = connection("guest", Submission.AUTHENTICATED);

        assertThatCode(() -> path.fetch().with(guest, new HashMap<>())).doesNotThrowAnyException();
        final Map<String, Object> indented = new HashMap<>();
        indented.put("indent", "yes");
        indented.put("process-xsl-pi", "no");
        assertThatCode(() -> path.fetch().with(guest, indented)).doesNotThrowAnyException();
    }
}
