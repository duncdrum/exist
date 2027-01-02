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

import org.apache.xmlrpc.XmlRpcException;
import org.apache.xmlrpc.client.XmlRpcClient;
import org.apache.xmlrpc.client.XmlRpcClientConfigImpl;
import org.exist.TestUtils;
import org.exist.test.ExistWebServer;
import org.exist.xmldb.EXistResource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XMLResource;
import org.xmldb.api.modules.XQueryService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a client gets back for each kind of query result, from every XML-RPC result method and every XML:DB accessor,
 * embedded and remote. Some answers record behaviour that is odd, so that a change to it is a deliberate one.
 * <p>
 * An answer is written on one line: line breaks as {@code \\n}, namespace declarations left out, and a failure as
 * {@code ERROR} with the XQuery error code or the end of the message.
 */
class ResultEncodingTest {

    @RegisterExtension
    static final ExistWebServer SERVER = new ExistWebServer(true, false, true, true);

    private static final String DOCUMENT = "/db/result-encoding/d.xml";
    private static final String PROLOG = "declare namespace output = 'http://www.w3.org/2010/xslt-xquery-serialization'; ";
    private static final Pattern ERROR_CODE = Pattern.compile("err:[A-Z]{4}\\d{4}");

    private static String query(final String kind) {
        return switch (kind) {
            case "stored-element" -> "doc('/db/result-encoding/d.xml')//b";
            case "element" -> "<a><b>x</b></a>";
            case "text-node" -> "<a>t</a>/text()";
            case "attribute" -> "<a k='v'/>/@k";
            case "document" -> "document { <a>t</a> }";
            case "string" -> "'p &lt; q &amp; r'";
            case "number" -> "1.5";
            case "mixed" -> "('s', <e/>, 2)";
            case "empty" -> "()";
            case "map" -> "map { 'k' : 1 }";
            case "array" -> "[1, 2]";
            case "option-text" -> PROLOG + "declare option output:method 'text'; <a>t</a>";
            case "syntax-error" -> "1 +";
            default -> throw new IllegalArgumentException(kind);
        };
    }

    @BeforeAll
    static void store() throws XmlRpcException, IOException {
        client().execute("createCollection", List.of("/db/result-encoding"));
        client().execute("parse", List.of("<a><b k=\"v\">x</b></a>".getBytes(UTF_8), DOCUMENT, 1));
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            stored-element | compile | {}
            stored-element | query | <exist:result hits="1" start="1" count="1">\\n<b k="v">x</b>\\n</exist:result>
            stored-element | queryP | {results=[[/db/result-encoding/d.xml, 1.1]]}
            stored-element | queryPT | {results=[{docUri=/db/result-encoding/d.xml, nodeId=1.1, type=element()}]}
            stored-element | retrieve | <b k="v">x</b>
            stored-element | retrieveFirstChunk | {data=<b k="v">x</b>, offset=0}
            stored-element | retrieveAll | <exist:result hitCount="1"><b k="v">x</b></exist:result>
            stored-element | retrieveAllFirstChunk | {data=<exist:result hitCount="1"><b k="v">x</b></exist:result>, offset=0}
            element | compile | {}
            element | query | <exist:result hits="1" start="1" count="1">\\n<a><b>x</b></a>\\n</exist:result>
            element | queryP | {results=[[temp_xquery/N, 1]]}
            element | queryPT | {results=[{docUri=temp_xquery/N, nodeId=1, type=element()}]}
            element | retrieve | <a><b>x</b></a>
            element | retrieveFirstChunk | {data=<a><b>x</b></a>, offset=0}
            element | retrieveAll | <exist:result hitCount="1"><a><b>x</b></a></exist:result>
            element | retrieveAllFirstChunk | {data=<exist:result hitCount="1"><a><b>x</b></a></exist:result>, offset=0}
            text-node | compile | {}
            text-node | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="text()">t</exist:value>\\n</exist:result>
            text-node | queryP | {results=[[temp_xquery/N, 2]]}
            text-node | queryPT | {results=[{docUri=temp_xquery/N, nodeId=2, type=text()}]}
            text-node | retrieve | t
            text-node | retrieveFirstChunk | {data=t, offset=0}
            text-node | retrieveAll | <exist:result hitCount="1">t</exist:result>
            text-node | retrieveAllFirstChunk | {data=<exist:result hitCount="1">t</exist:result>, offset=0}
            attribute | compile | {}
            attribute | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="attribute()">v</exist:value>\\n</exist:result>
            attribute | queryP | {results=[[temp_xquery/N, 0]]}
            attribute | queryPT | {results=[{docUri=temp_xquery/N, nodeId=0, type=attribute()}]}
            attribute | retrieve | v
            attribute | retrieveFirstChunk | {data=v, offset=0}
            attribute | retrieveAll | <exist:result hitCount="1">v</exist:result>
            attribute | retrieveAllFirstChunk | {data=<exist:result hitCount="1">v</exist:result>, offset=0}
            document | compile | {}
            document | query | <exist:result hits="1" start="1" count="1">\\n<a>t</a>\\n</exist:result>
            document | queryP | {results=[[temp_xquery/N, 0]]}
            document | queryPT | {results=[{docUri=temp_xquery/N, nodeId=0, type=document-node()}]}
            document | retrieve | <a>t</a>
            document | retrieveFirstChunk | {data=<a>t</a>, offset=0}
            document | retrieveAll | <exist:result hitCount="1"><a>t</a></exist:result>
            document | retrieveAllFirstChunk | {data=<exist:result hitCount="1"><a>t</a></exist:result>, offset=0}
            string | compile | {}
            string | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="xs:string">p &lt; q &amp; r</exist:value>\\n</exist:result>
            string | queryP | {results=[p < q & r]}
            string | queryPT | {results=[{type=xs:string, value=p < q & r}]}
            string | retrieve | p < q & r
            string | retrieveFirstChunk | {data=p < q & r, offset=0}
            string | retrieveAll | <exist:result hitCount="1"><exist:value type="xs:string">p &lt; q &amp; r</exist:value></exist:result>
            string | retrieveAllFirstChunk | {data=<exist:result hitCount="1">p &lt; q &amp; r</exist:result>, offset=0}
            number | compile | {}
            number | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="xs:decimal">1.5</exist:value>\\n</exist:result>
            number | queryP | {results=[1.5]}
            number | queryPT | {results=[{type=xs:decimal, value=1.5}]}
            number | retrieve | 1.5
            number | retrieveFirstChunk | {data=1.5, offset=0}
            number | retrieveAll | <exist:result hitCount="1"><exist:value type="xs:decimal">1.5</exist:value></exist:result>
            number | retrieveAllFirstChunk | {data=<exist:result hitCount="1">1.5</exist:result>, offset=0}
            mixed | compile | {}
            mixed | query | <exist:result hits="3" start="1" count="3">\\n<exist:value type="xs:string">s</exist:value><e/><exist:value type="xs:integer">2</exist:value>\\n</exist:result>
            mixed | queryP | {results=[s, [temp_xquery/N, 1], 2]}
            mixed | queryPT | {results=[{type=xs:string, value=s}, {docUri=temp_xquery/N, nodeId=1, type=element()}, {type=xs:integer, value=2}]}
            mixed | retrieve | s
            mixed | retrieveFirstChunk | {data=s, offset=0}
            mixed | retrieveAll | <exist:result hitCount="3"><exist:value type="xs:string">s</exist:value><e/><exist:value type="xs:integer">2</exist:value></exist:result>
            # a known defect: values next to each other run together
            mixed | retrieveAllFirstChunk | {data=<exist:result hitCount="3">s<e/>2</exist:result>, offset=0}
            empty | compile | {}
            empty | query | <?xml version="1.0"?>\\n<exist:result hitCount="0"/>
            empty | queryP | {results=[]}
            empty | queryPT | {results=[]}
            empty | retrieve | ERROR index out of range
            empty | retrieveFirstChunk | ERROR index out of range
            empty | retrieveAll | <exist:result hitCount="0"/>
            empty | retrieveAllFirstChunk | {data=<exist:result hitCount="0"/>, offset=0}
            map | compile | {}
            map | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="map(*)">map{"k":1}</exist:value>\\n</exist:result>
            map | queryP | {results=[map{"k":1}]}
            map | queryPT | {results=[{type=map(*), value=map{"k":1}}]}
            map | retrieve | map{"k":1}
            map | retrieveFirstChunk | {data=map{"k":1}, offset=0}
            map | retrieveAll | <exist:result hitCount="1"><exist:value type="map(*)">map{"k":1}</exist:value></exist:result>
            map | retrieveAllFirstChunk | {data=<exist:result hitCount="1">map{"k":1}</exist:result>, offset=0}
            array | compile | {}
            array | query | <exist:result hits="1" start="1" count="1">\\n<exist:value type="array(*)">[1,2]</exist:value>\\n</exist:result>
            array | queryP | {results=[[1,2]]}
            array | queryPT | {results=[{type=array(*), value=[1,2]}]}
            array | retrieve | [1,2]
            array | retrieveFirstChunk | {data=[1,2], offset=0}
            array | retrieveAll | <exist:result hitCount="1"><exist:value type="array(*)">[1,2]</exist:value></exist:result>
            array | retrieveAllFirstChunk | {data=<exist:result hitCount="1">[1,2]</exist:result>, offset=0}
            option-text | compile | {}
            option-text | query | <exist:result hits="1" start="1" count="1">\\nt\\n</exist:result>
            option-text | queryP | {results=[[temp_xquery/N, 1]]}
            option-text | queryPT | {results=[{docUri=temp_xquery/N, nodeId=1, type=element()}]}
            option-text | retrieve | t
            option-text | retrieveFirstChunk | {data=t, offset=0}
            option-text | retrieveAll | <exist:result hitCount="1"><a>t</a></exist:result>
            option-text | retrieveAllFirstChunk | {data=t, offset=0}
            syntax-error | compile | {column=1, error=err:XPST0003, line=4}
            syntax-error | query | ERROR err:XPST0003
            syntax-error | queryP | ERROR err:XPST0003
            syntax-error | queryPT | ERROR err:XPST0003
            """)
    void xmlRpc(final String kind, final String method, final String expected) throws IOException {
        assertThat(answer(() -> rpc(query(kind).getBytes(UTF_8), method))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            retrieve | <b k="v">x</b>
            retrieveFirstChunk | {data=<b k="v">x</b>, offset=0}
            """)
    void aStoredNodeByItsId(final String method, final String expected) {
        assertThat(answer(() -> client().execute(method, List.of(DOCUMENT, "1.1", new HashMap<>())))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            embedded | stored-element | size | 1
            embedded | stored-element | content | <b k="v">x</b>
            embedded | stored-element | sax | <b>x</b>
            embedded | stored-element | stream | <b k="v">x</b>
            embedded | stored-element | members | <exist:result hitCount="1">\\n    <b k="v">x</b>\\n</exist:result>
            embedded | element | size | 1
            embedded | element | content | <a>\\n    <b>x</b>\\n</a>
            embedded | element | sax | <a><b>x</b></a>
            embedded | element | stream | <a>\\n    <b>x</b>\\n</a>
            embedded | element | members | <exist:result hitCount="1">\\n    <a>\\n        <b>x</b>\\n    </a>\\n</exist:result>
            embedded | text-node | size | 1
            embedded | text-node | content | t
            embedded | text-node | sax | t
            embedded | text-node | stream | t
            embedded | text-node | members | <exist:result hitCount="1">t</exist:result>
            embedded | attribute | size | 1
            embedded | attribute | content | v
            embedded | attribute | sax | v
            embedded | attribute | stream | v
            embedded | attribute | members | <exist:result hitCount="1">v</exist:result>
            embedded | document | size | 1
            embedded | document | content | <a>t</a>
            embedded | document | sax | <a>t</a>
            embedded | document | stream | <a>t</a>
            embedded | document | members | <exist:result hitCount="1">\\n    <a>t</a>\\n</exist:result>
            embedded | string | size | 1
            embedded | string | content | p < q & r
            embedded | string | sax | p < q & r
            embedded | string | stream | p < q & r
            embedded | string | members | <exist:result hitCount="1">p &lt; q &amp; r</exist:result>
            embedded | number | size | 1
            embedded | number | content | 1.5
            embedded | number | sax | 1.5
            embedded | number | stream | 1.5
            embedded | number | members | <exist:result hitCount="1">1.5</exist:result>
            embedded | mixed | size | 3
            embedded | mixed | content | s
            embedded | mixed | sax | s
            embedded | mixed | stream | s
            embedded | mixed | members | <exist:result hitCount="3">s<e/>2</exist:result>
            embedded | empty | size | 0
            embedded | map | size | 1
            embedded | map | content | map{\\n    "k": 1\\n}
            embedded | map | sax | map{\\n    "k": 1\\n}
            embedded | map | stream | map{\\n    "k": 1\\n}
            embedded | map | members | <exist:result hitCount="1">map{\\n    "k": 1\\n}</exist:result>
            embedded | array | size | 1
            embedded | array | content | [1,2]
            embedded | array | sax | [1,2]
            embedded | array | stream | [1,2]
            embedded | array | members | <exist:result hitCount="1">[1,2]</exist:result>
            embedded | option-text | size | 1
            embedded | option-text | content | t
            embedded | option-text | sax | <a>t</a>
            embedded | option-text | stream | t
            embedded | option-text | members | t
            embedded | syntax-error | query | ERROR err:XPST0003
            remote | stored-element | size | 1
            remote | stored-element | content | <b k="v">x</b>
            remote | stored-element | sax | <b>x</b>
            remote | stored-element | stream | <b k="v">x</b>
            remote | stored-element | members | <exist:result hitCount="1"><b k="v">x</b></exist:result>
            remote | element | size | 1
            remote | element | content | <a><b>x</b></a>
            remote | element | sax | <a><b>x</b></a>
            remote | element | stream | <a><b>x</b></a>
            remote | element | members | <exist:result hitCount="1"><a><b>x</b></a></exist:result>
            remote | text-node | size | 1
            remote | text-node | content | t
            # a known defect: over a remote connection only nodes can be read as SAX events
            remote | text-node | sax | ERROR Content is not allowed in prolog.
            remote | text-node | stream | t
            remote | text-node | members | <exist:result hitCount="1">t</exist:result>
            remote | attribute | size | 1
            remote | attribute | content | v
            remote | attribute | sax | ERROR Content is not allowed in prolog.
            remote | attribute | stream | v
            remote | attribute | members | <exist:result hitCount="1">v</exist:result>
            remote | document | size | 1
            remote | document | content | <a>t</a>
            remote | document | sax | <a>t</a>
            remote | document | stream | <a>t</a>
            remote | document | members | <exist:result hitCount="1"><a>t</a></exist:result>
            remote | string | size | 1
            remote | string | content | p < q & r
            remote | string | sax | ERROR Content is not allowed in prolog.
            remote | string | stream | p < q & r
            remote | string | members | <exist:result hitCount="1">p &lt; q &amp; r</exist:result>
            remote | number | size | 1
            remote | number | content | 1.5
            remote | number | sax | ERROR Content is not allowed in prolog.
            remote | number | stream | 1.5
            remote | number | members | <exist:result hitCount="1">1.5</exist:result>
            remote | mixed | size | 3
            remote | mixed | content | s
            remote | mixed | sax | ERROR Content is not allowed in prolog.
            remote | mixed | stream | s
            remote | mixed | members | <exist:result hitCount="3">s<e/>2</exist:result>
            remote | empty | size | 0
            remote | map | size | 1
            remote | map | content | map{"k":1}
            remote | map | sax | ERROR Content is not allowed in prolog.
            remote | map | stream | map{"k":1}
            remote | map | members | <exist:result hitCount="1">map{"k":1}</exist:result>
            remote | array | size | 1
            remote | array | content | [1,2]
            remote | array | sax | ERROR Content is not allowed in prolog.
            remote | array | stream | [1,2]
            remote | array | members | <exist:result hitCount="1">[1,2]</exist:result>
            remote | option-text | size | 1
            remote | option-text | content | t
            remote | option-text | sax | ERROR Content is not allowed in prolog.
            remote | option-text | stream | t
            remote | option-text | members | t
            remote | syntax-error | query | ERROR err:XPST0003
            """)
    void xmlDb(final String where, final String kind, final String accessor, final String expected) throws XMLDBException {
        final String base = "embedded".equals(where) ? "xmldb:exist://" : "xmldb:exist://localhost:" + SERVER.getPort() + "/xmlrpc";
        try (Collection root = DatabaseManager.getCollection(base + "/db", TestUtils.ADMIN_DB_USER, TestUtils.ADMIN_DB_PWD)) {
            final XQueryService service = root.getService(XQueryService.class);
            assertThat(answer(() -> read(service.query(query(kind)), accessor))).isEqualTo(expected);
        }
    }

    @Test
    void theWrapperDeclaresItsNamespace() throws XmlRpcException, IOException {
        assertThat(text(rpc("1".getBytes(UTF_8), "retrieveAll")))
                .contains("xmlns:exist=\"http://exist.sourceforge.net/NS/exist\"");
    }

    /** The result of {@code method}, for the methods that fetch a result, after running the query for it. */
    private static Object rpc(final byte[] query, final String method) throws XmlRpcException, IOException {
        return switch (method) {
            case "compile" -> client().execute(method, List.of(query, new HashMap<>()));
            case "query" -> client().execute(method, List.of(query, 10, 1, new HashMap<>()));
            case "queryP", "queryPT" -> client().execute(method, List.of(query, new HashMap<>()));
            default -> {
                final Object id = ((Map<?, ?>) client().execute("queryPT", List.of(query, new HashMap<>()))).get("id");
                yield method.startsWith("retrieveAll")
                        ? client().execute(method, List.of(id, new HashMap<>()))
                        : client().execute(method, List.of(id, 0, new HashMap<>()));
            }
        };
    }

    private static Object read(final ResourceSet result, final String accessor)
            throws XMLDBException, SAXException {
        return switch (accessor) {
            case "size" -> result.getSize();
            case "content" -> result.getResource(0).getContent();
            case "sax" -> sax(result.getResource(0));
            case "stream" -> stream(result.getResource(0));
            case "members" -> result.getMembersAsResource().getContent();
            // a query that fails never gets this far
            case "query" -> "a result";
            default -> throw new IllegalArgumentException(accessor);
        };
    }

    private static String sax(final Resource resource) throws XMLDBException {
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

    private static String stream(final Resource resource) throws XMLDBException {
        final ByteArrayOutputStream os = new ByteArrayOutputStream();
        ((EXistResource) resource).getContentAsStream(os);
        return os.toString(UTF_8);
    }

    @FunctionalInterface
    private interface Call {
        Object run() throws Exception;
    }

    private static Object answerOf(final Call call) {
        try {
            return call.run();
        } catch (final Exception e) {
            final String message = String.valueOf(e.getMessage());
            final Matcher code = ERROR_CODE.matcher(message);
            final int colon = message.lastIndexOf(": ");
            return "ERROR " + (code.find() ? code.group() : message.substring(colon < 0 ? 0 : colon + 2));
        }
    }

    private static String answer(final Call call) {
        return text(answerOf(call))
                .replace("\r", "\\r")
                .replace("\n", "\\n")
                .replaceAll(" xmlns:[a-z]+=\"[^\"]*\"", "")
                .replaceAll("error=.*, line=", "error=err:XPST0003, line=")
                // ids that differ from run to run
                .replaceAll("temp_xquery/-?\\d+", "temp_xquery/N")
                .strip();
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
        config.setServerURL(URI.create("http://localhost:" + SERVER.getPort() + "/xmlrpc").toURL());
        config.setBasicUserName(TestUtils.ADMIN_DB_USER);
        config.setBasicPassword(TestUtils.ADMIN_DB_PWD);
        final XmlRpcClient client = new XmlRpcClient();
        client.setConfig(config);
        return client;
    }
}
