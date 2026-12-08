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

import org.exist.TestUtils;
import org.exist.storage.serializers.EXistOutputKeys;
import org.exist.test.ExistWebServer;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XQueryService;

import javax.xml.transform.OutputKeys;
import java.io.ByteArrayOutputStream;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;


/**
 * Maps, arrays and functions returned through the XML:DB API, embedded and over XML-RPC. They have no string value, so
 * a client gets them serialized: with the adaptive method, or with JSON when it asks for that.
 */
@ParameterizedClass(name = "{0}")
@MethodSource("data")
class FunctionItemResultTest {

    @RegisterExtension
    static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true);

    @Parameter(0)
    String label;

    @Parameter(1)
    String baseUri;

    @AutoClose
    private Collection root;

    static Stream<Arguments> data() {
        return Stream.of(
                Arguments.of("local", "xmldb:exist://"),
                Arguments.of("remote", "xmldb:exist://localhost:%d/xmlrpc")
        );
    }

    @BeforeEach
    void setUp() throws XMLDBException {
        root = DatabaseManager.getCollection(baseUri.formatted(existWebServer.getPort()) + "/db",
                TestUtils.ADMIN_DB_USER, TestUtils.ADMIN_DB_PWD);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            map { 'prop1' : 'value 1' } | map{"prop1":"value 1"}
            ['a', 2] | ["a",2]
            map {} | map{}
            [] | []
            map { 'a' : [1, 2] } | map{"a":[1,2]}
            map { 'n' : <x/> } | map{"n":<x/>}
            fn:count#1 | fn:count#1
            """)
    void isSerializedWithTheAdaptiveMethod(final String query, final String expected) throws XMLDBException {
        assertThat(content(execute(query, null), 0)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            map { 'prop1' : 'value 1' } | {"prop1":"value 1"}
            ['a', 2] | ["a",2]
            """)
    void isSerializedAsJsonWhenTheServiceAsksForIt(final String query, final String expected) throws XMLDBException {
        assertThat(content(execute(query, "json"), 0)).isEqualTo(expected);
    }

    @Test
    void isSerializedAsJsonWhenTheQueryAsksForIt() throws XMLDBException {
        final String query = """
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "json";
                map { 'prop1' : 'value 1' }""";
        assertThat(content(execute(query, null), 0)).isEqualTo("{\"prop1\":\"value 1\"}");
    }

    @Test
    void leavesTheOtherItemsOfTheSequenceAsTheyWere() throws XMLDBException {
        final ResourceSet result = execute("'a', map { 'k' : 1 }, 2, <x>y</x>", null);
        assertThat(result.getSize()).isEqualTo(4);
        assertThat(content(result, 0)).isEqualTo("a");
        assertThat(content(result, 1)).isEqualTo("map{\"k\":1}");
        assertThat(content(result, 2)).isEqualTo("2");
        assertThat(content(result, 3)).isEqualTo("<x>y</x>");
    }

    @Test
    void isPartOfTheCombinedResource() throws XMLDBException {
        final String all = execute("map { 'prop1' : 'value 1' }", null).getMembersAsResource().getContent().toString();
        assertThat(all).contains("map{\"prop1\":\"value 1\"}");
    }

    @Test
    void followsTheIndentProperty() throws XMLDBException {
        final String indented = content(execute("map { 'a' : 1 }", null, "yes"), 0);
        assertThat(indented).contains("\n");
    }

    @Test
    void isJsonInTheCombinedResourceWhenTheServiceAsksForIt() throws XMLDBException {
        final String all = execute("map { 'prop1' : 'value 1' }", "json").getMembersAsResource().getContent().toString();
        // known difference: embedded, asking for JSON also writes the wrapper as JSON, which holds the map as a string
        final String expected = "local".equals(label)
                ? "{\\\"prop1\\\":\\\"value 1\\\"}"
                : "{\"prop1\":\"value 1\"}";
        assertThat(all).contains(expected);
    }

    @Test
    void isTheSameAsAStream() throws XMLDBException {
        final ByteArrayOutputStream os = new ByteArrayOutputStream();
        ((EXistResource) execute("map { 'prop1' : 'value 1' }", null).getResource(0)).getContentAsStream(os);
        assertThat(os.toString(UTF_8)).isEqualTo("map{\"prop1\":\"value 1\"}");
    }

    @Test
    void followsTheOtherJsonSettingsOfTheService() throws XMLDBException {
        final XQueryService service = root.getService(XQueryService.class);
        service.setProperty(OutputKeys.INDENT, "no");
        service.setProperty(OutputKeys.METHOD, "json");
        service.setProperty(EXistOutputKeys.ALLOW_DUPLICATE_NAMES, "yes");
        final String json = content(service.query("map { 1 : 'a', '1' : 'b' }"), 0);
        assertThat(json).contains("\"1\":\"a\"", "\"1\":\"b\"");
    }

    @Test
    void doesNotKeepTheOptionsOfAnEarlierQuery() throws XMLDBException {
        final XQueryService service = root.getService(XQueryService.class);
        service.setProperty(OutputKeys.INDENT, "no");
        content(service.query("""
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "json";
                map { 'a' : 1 }"""), 0);
        assertThat(content(service.query("fn:count#1"), 0)).isEqualTo("fn:count#1");
    }

    @Test
    void doesNotKeepTheOptionsOfAnEarlierQueryForNodes() throws XMLDBException {
        final XQueryService service = root.getService(XQueryService.class);
        service.setProperty(OutputKeys.INDENT, "no");
        assertThat(content(service.query("""
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "text";
                <a><b>x</b></a>"""), 0)).isEqualTo("x");
        assertThat(content(service.query("<a><b>x</b></a>"), 0)).isEqualTo("<a><b>x</b></a>");
    }

    private ResourceSet execute(final String query, final String method) throws XMLDBException {
        return execute(query, method, "no");
    }

    private ResourceSet execute(final String query, final String method, final String indent) throws XMLDBException {
        final XQueryService service = root.getService(XQueryService.class);
        // set both ways: embedded collections indent by default, XML-RPC ones do not
        service.setProperty(OutputKeys.INDENT, indent);
        if (method != null) {
            service.setProperty(OutputKeys.METHOD, method);
        }
        return service.query(query);
    }

    private static String content(final ResourceSet result, final int position) throws XMLDBException {
        return result.getResource(position).getContent().toString();
    }
}
