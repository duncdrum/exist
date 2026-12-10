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

import org.apache.xmlrpc.client.XmlRpcClient;
import org.apache.xmlrpc.client.XmlRpcClientConfigImpl;
import org.exist.TestUtils;
import org.exist.test.ExistWebServer;
import org.exist.xmldb.EXistResource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xml.sax.Attributes;
import org.xml.sax.helpers.DefaultHandler;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.modules.XMLResource;
import org.xmldb.api.modules.XQueryService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * What a client gets back for each kind of query result, from every XML-RPC result method and every XML:DB accessor,
 * embedded and remote. The expected answers are in {@code result-encoding.txt}; some of them record behaviour that is
 * odd, so that a change to it is a deliberate one. After an intended change, copy the file the failing test names over
 * the expected one.
 */
public class ResultEncodingTest {

    @RegisterExtension
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true);

    private static final String EXPECTED = "result-encoding.txt";
    private static final String PROLOG = "declare namespace output = 'http://www.w3.org/2010/xslt-xquery-serialization'; ";

    private static final Map<String, String> QUERIES = new LinkedHashMap<>();
    static {
        QUERIES.put("stored-element", "doc('/db/result-encoding/d.xml')//b");
        QUERIES.put("element", "<a><b>x</b></a>");
        QUERIES.put("text-node", "<a>t</a>/text()");
        QUERIES.put("attribute", "<a k='v'/>/@k");
        QUERIES.put("document", "document { <a>t</a> }");
        QUERIES.put("string", "'p &lt; q &amp; r'");
        QUERIES.put("number", "1.5");
        QUERIES.put("mixed", "('s', <e/>, 2)");
        QUERIES.put("empty", "()");
        QUERIES.put("map", "map { 'k' : 1 }");
        QUERIES.put("array", "[1, 2]");
        QUERIES.put("option-text", PROLOG + "declare option output:method 'text'; <a>t</a>");
        QUERIES.put("syntax-error", "1 +");
    }

    private final List<String> records = new ArrayList<>();

    @Test
    void everyResultIsEncodedAsExpected() throws Exception {
        store();
        recordRpc();
        recordXmldb("embedded", "xmldb:exist://");
        recordXmldb("remote", "xmldb:exist://localhost:" + existWebServer.getPort() + "/xmlrpc");

        final String actual = String.join("\n", records) + "\n";
        try (InputStream in = ResultEncodingTest.class.getResourceAsStream(EXPECTED)) {
            if (in == null || !actual.equals(new String(in.readAllBytes(), UTF_8))) {
                write(actual);
            }
        }
        try (InputStream in = ResultEncodingTest.class.getResourceAsStream(EXPECTED)) {
            assertNotNull(in, "no expected answers yet, see target/" + EXPECTED);
            assertEquals(new String(in.readAllBytes(), UTF_8), actual, "see target/" + EXPECTED);
        }
    }

    private static void write(final String actual) throws IOException {
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", EXPECTED), actual);
    }

    private static void store() throws Exception {
        final XmlRpcClient client = client();
        client.execute("createCollection", List.of("/db/result-encoding"));
        client.execute("parse", List.of("<a><b k=\"v\">x</b></a>".getBytes(UTF_8), "/db/result-encoding/d.xml", 1));
    }

    private void recordRpc() throws Exception {
        final XmlRpcClient client = client();
        for (final Map.Entry<String, String> query : QUERIES.entrySet()) {
            final String name = "rpc " + query.getKey();
            final byte[] xquery = query.getValue().getBytes(UTF_8);
            record(name + " compile", () -> client.execute("compile", List.of(xquery, new HashMap<>())));
            record(name + " query", () -> client.execute("query", List.of(xquery, 10, 1, new HashMap<>())));
            record(name + " queryP", () -> client.execute("queryP", List.of(xquery, new HashMap<>())));
            record(name + " queryPT", () -> client.execute("queryPT", List.of(xquery, new HashMap<>())));
            final Object response = attempt(() -> client.execute("queryPT", List.of(xquery, new HashMap<>())));
            if (response instanceof Map<?, ?> map && map.get("id") instanceof Integer id) {
                record(name + " retrieve", () -> client.execute("retrieve", List.of(id, 0, new HashMap<>())));
                record(name + " retrieveFirstChunk", () -> client.execute("retrieveFirstChunk", List.of(id, 0, new HashMap<>())));
                record(name + " retrieveAll", () -> client.execute("retrieveAll", List.of(id, new HashMap<>())));
                record(name + " retrieveAllFirstChunk", () -> client.execute("retrieveAllFirstChunk", List.of(id, new HashMap<>())));
            }
        }
        record("rpc stored node retrieve", () -> client.execute("retrieve",
                List.of("/db/result-encoding/d.xml", "1.1", new HashMap<>())));
        record("rpc stored node retrieveFirstChunk", () -> client.execute("retrieveFirstChunk",
                List.of("/db/result-encoding/d.xml", "1.1", new HashMap<>())));
    }

    private void recordXmldb(final String where, final String uri) throws Exception {
        final Collection root = DatabaseManager.getCollection(uri + "/db", TestUtils.ADMIN_DB_USER, TestUtils.ADMIN_DB_PWD);
        for (final Map.Entry<String, String> query : QUERIES.entrySet()) {
            final String name = where + " " + query.getKey();
            // a service each: the embedded one keeps the options a query declared
            final XQueryService service = root.getService(XQueryService.class);
            final Object result = attempt(() -> service.query(query.getValue()));
            if (!(result instanceof ResourceSet set)) {
                records.add(name + " query => " + result);
                continue;
            }
            record(name + " size", set::getSize);
            if (set.getSize() > 0) {
                record(name + " content", () -> set.getResource(0).getContent());
                record(name + " sax", () -> sax(set.getResource(0)));
                record(name + " stream", () -> stream(set.getResource(0)));
                record(name + " members", () -> set.getMembersAsResource().getContent());
            }
        }
        root.close();
    }

    private static String sax(final Resource resource) throws Exception {
        final StringBuilder events = new StringBuilder();
        ((XMLResource) resource).getContentAsSAX(new DefaultHandler() {
            @Override
            public void startElement(final String uri, final String localName, final String qName, final Attributes atts) {
                events.append('<').append(qName).append('>');
            }

            @Override
            public void endElement(final String uri, final String localName, final String qName) {
                events.append("</").append(qName).append('>');
            }

            @Override
            public void characters(final char[] ch, final int start, final int length) {
                events.append(ch, start, length);
            }
        });
        return events.toString();
    }

    private static String stream(final Resource resource) throws Exception {
        final ByteArrayOutputStream os = new ByteArrayOutputStream();
        ((EXistResource) resource).getContentAsStream(os);
        return os.toString(UTF_8);
    }

    private static Object attempt(final Callable<Object> call) {
        try {
            return call.call();
        } catch (final Exception e) {
            return "ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    private void record(final String label, final Callable<Object> call) {
        records.add(label + " => " + text(attempt(call))
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                // ids that differ from run to run
                .replaceAll("temp_xquery/-?\\d+", "temp_xquery/N")
                .replaceAll("String/-?\\d+", "String/N"));
    }

    /** A response as text: byte arrays decoded, maps in key order and without their result set handles. */
    private static String text(final Object value) {
        if (value instanceof byte[] bytes) {
            return new String(bytes, UTF_8);
        }
        if (value instanceof Object[] array) {
            return Arrays.stream(array).map(ResultEncodingTest::text).toList().toString();
        }
        if (value instanceof Map<?, ?> map) {
            final Map<String, String> sorted = new TreeMap<>();
            map.forEach((k, v) -> {
                if (!"id".equals(k) && !"hash".equals(k)) {
                    sorted.put(String.valueOf(k), text(v));
                }
            });
            return sorted.toString();
        }
        return String.valueOf(value);
    }

    private static XmlRpcClient client() throws IOException {
        final XmlRpcClientConfigImpl config = new XmlRpcClientConfigImpl();
        config.setEnabledForExtensions(true);
        config.setServerURL(URI.create("http://localhost:" + existWebServer.getPort() + "/xmlrpc").toURL());
        config.setBasicUserName(TestUtils.ADMIN_DB_USER);
        config.setBasicPassword(TestUtils.ADMIN_DB_PWD);
        final XmlRpcClient client = new XmlRpcClient();
        client.setConfig(config);
        return client;
    }
}
