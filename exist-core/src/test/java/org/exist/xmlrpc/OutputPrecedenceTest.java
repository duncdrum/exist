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
import org.exist.test.ExistWebServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.Database;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XQueryService;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which output setting wins in each interface: what the caller asks for, or what the query declares.
 * <p>
 * A row lists the output seen in nine situations, in this order: nothing set; the query declares the first value,
 * then the second; the caller sets the first value, then the second; query and caller disagree, both ways;
 * and the same two disagreements with the query using {@code util:declare-option}.
 */
class OutputPrecedenceTest {

    @RegisterExtension
    static final ExistWebServer SERVER = new ExistWebServer(true, false, true, true);

    private static final Pattern INDENTED = Pattern.compile("<a>\\s*\\n\\s*<b/>");
    private static final Pattern ADAPTIVE_MAP = Pattern.compile("map\\s*\\{");

    /** A setting with two values that can be told apart in the output. */
    private enum Setting {
        INDENT("indent", "yes", "no", "<a><b/></a>"),
        METHOD("method", "json", "adaptive", "map { 'k' : 1 }");

        private final String key;
        private final String first;
        private final String second;
        private final String body;

        Setting(final String key, final String first, final String second, final String body) {
            this.key = key;
            this.first = first;
            this.second = second;
            this.body = body;
        }

        String query(final String declared, final boolean atRunTime) {
            if (declared == null) {
                return body;
            }
            final String prolog = "declare namespace output = 'http://www.w3.org/2010/xslt-xquery-serialization';\n";
            return atRunTime
                    ? prolog + """
                    declare namespace util = 'http://exist-db.org/xquery/util';
                    (util:declare-option('output:%s', '%s'))[0], %s""".formatted(key, declared, body)
                    : prolog + "declare option output:%s '%s';\n%s".formatted(key, declared, body);
        }

        String seen(final String sent) {
            // a JSON method for all results also writes the exist:result wrapper as JSON, which escapes the quotes
            final String output = sent.replace("\\\"", "\"");
            if (this == INDENT && output.contains("<b/>")) {
                return INDENTED.matcher(output).find() ? first : second;
            }
            if (this == METHOD && output.contains("\"k\"")) {
                return ADAPTIVE_MAP.matcher(output).find() ? second : first;
            }
            if (output.startsWith("HTTP ")) {
                return "error";
            }
            System.out.println("UNREAD " + output.replace("\n", " "));
            return "?";
        }
    }

    @FunctionalInterface
    private interface Call {
        String run(String query, Map<String, Object> caller) throws Exception;
    }

    @BeforeAll
    static void register() throws ReflectiveOperationException, XMLDBException {
        DatabaseManager.registerDatabase((Database) Class.forName("org.exist.xmldb.DatabaseImpl").getDeclaredConstructor().newInstance());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            embedded                            | yes yes no yes no no yes yes no
            remote                              | no yes no yes no no yes yes no
            query                               | no yes no yes no no yes yes no
            queryP+retrieve                     | no yes no yes no no yes yes no
            queryP+retrieveFirstChunk           | no yes no yes no no yes yes no
            executeQuery+retrieveAll            | no yes no yes no no yes yes no
            executeQuery+retrieveAllFirstChunk  | no yes no yes no no yes yes no
            rest-get                            | yes yes no yes no no yes yes no
            rest-post                           | yes yes no yes no no yes yes no
            rest-stored                         | yes yes no yes no no yes yes no
            """)
    void indentation(final String name, final String expected) throws Exception {
        assertThat(row(Setting.INDENT, call(name))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            embedded                            | adaptive json adaptive json adaptive adaptive json json adaptive
            remote                              | adaptive json adaptive json adaptive adaptive json json adaptive
            query                               | adaptive json adaptive json adaptive adaptive json json adaptive
            queryP+retrieve                     | adaptive json adaptive json adaptive adaptive json json adaptive
            queryP+retrieveFirstChunk           | adaptive json adaptive json adaptive adaptive json json adaptive
            executeQuery+retrieveAll            | adaptive json adaptive json adaptive adaptive json json adaptive
            executeQuery+retrieveAllFirstChunk  | adaptive json adaptive json adaptive adaptive json json adaptive
            rest-get                            | error json adaptive json adaptive adaptive json json adaptive
            rest-post                           | error json adaptive json adaptive adaptive json json adaptive
            rest-stored                         | error json adaptive json adaptive adaptive json json adaptive
            """)
    void methodForAMap(final String name, final String expected) throws Exception {
        assertThat(row(Setting.METHOD, call(name))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"embedded", "remote"})
    void aSettingOfNodesAloneAlsoReachesThem(final String name) throws Exception {
        rpc().execute("parse", List.of("<a/>".getBytes(UTF_8), "/db/stored.xml", 1));

        assertThat(call(name).run("doc('/db/stored.xml')/a", Map.of("add-exist-id", "all"))).contains("exist:id");
    }

    private static String row(final Setting setting, final Call call) throws Exception {
        final String a = setting.first;
        final String b = setting.second;
        // declared by the query, set by the caller, whether declared at run time
        final String[][] situations = {
                {null, null, null},
                {a, null, null}, {b, null, null},
                {null, a, null}, {null, b, null},
                {a, b, null}, {b, a, null},
                {a, b, "run time"}, {b, a, "run time"}};
        final List<String> seen = new ArrayList<>();
        for (final String[] s : situations) {
            final Map<String, Object> caller = s[1] == null ? Map.of() : Map.of(setting.key, s[1]);
            seen.add(setting.seen(call.run(setting.query(s[0], s[2] != null), caller)));
        }
        return String.join(" ", seen);
    }

    private static Call call(final String name) {
        return switch (name) {
            case "embedded" -> (q, c) -> xmldb("xmldb:exist:///db", q, c);
            case "remote" -> (q, c) -> xmldb("xmldb:exist://localhost:" + SERVER.getPort() + "/xmlrpc/db", q, c);
            case "query" -> (q, c) -> text(rpc().execute("query", List.of(q.getBytes(UTF_8), 1, 1, new HashMap<>(c))));
            case "queryP+retrieve" -> (q, c) -> text(rpc().execute("retrieve", List.of(queryP(q, c), 0, new HashMap<>(c))));
            case "queryP+retrieveFirstChunk" -> (q, c) -> chunk(rpc().execute("retrieveFirstChunk", List.of(queryP(q, c), 0, new HashMap<>(c))));
            case "executeQuery+retrieveAll" -> (q, c) -> text(rpc().execute("retrieveAll", List.of(executeQuery(q, c), new HashMap<>(c))));
            case "executeQuery+retrieveAllFirstChunk" -> (q, c) -> chunk(rpc().execute("retrieveAllFirstChunk", List.of(executeQuery(q, c), new HashMap<>(c))));
            case "rest-get" -> (q, c) -> http(HttpRequest.newBuilder(
                    URI.create(rest() + "?_wrap=no&_query=" + URLEncoder.encode(q, UTF_8) + parameters(c))));
            case "rest-post" -> OutputPrecedenceTest::restPost;
            case "rest-stored" -> OutputPrecedenceTest::restStored;
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static XmlRpcClient rpc() throws IOException {
        final XmlRpcClient client = new XmlRpcClient();
        final XmlRpcClientConfigImpl config = new XmlRpcClientConfigImpl();
        config.setEnabledForExtensions(true);
        config.setServerURL(URI.create("http://localhost:" + SERVER.getPort() + "/xmlrpc").toURL());
        config.setBasicUserName("admin");
        config.setBasicPassword("");
        client.setConfig(config);
        return client;
    }

    private static Object queryP(final String query, final Map<String, Object> caller) throws XmlRpcException, IOException {
        return ((Map<?, ?>) rpc().execute("queryP", List.of(query.getBytes(UTF_8), new HashMap<>(caller)))).get("id");
    }

    private static Object executeQuery(final String query, final Map<String, Object> caller) throws XmlRpcException, IOException {
        return rpc().execute("executeQuery", List.of(query.getBytes(UTF_8), new HashMap<>(caller)));
    }

    private static String text(final Object bytes) {
        return new String((byte[]) bytes, UTF_8);
    }

    private static String chunk(final Object reply) {
        return text(((Map<?, ?>) reply).get("data"));
    }

    private static String xmldb(final String base, final String query, final Map<String, Object> caller) throws XMLDBException {
        try (Collection db = DatabaseManager.getCollection(base, "admin", "")) {
            final XQueryService service = db.getService(XQueryService.class);
            // the remote service shares its properties with the collection: start from a clean one each time
            for (final Map.Entry<String, Object> property : caller.entrySet()) {
                service.setProperty(property.getKey(), (String) property.getValue());
            }
            return String.valueOf(service.query(query).getResource(0).getContent());
        }
    }

    private static String rest() {
        return "http://localhost:" + SERVER.getPort() + "/rest/db";
    }

    private static String parameters(final Map<String, Object> caller) {
        final StringBuilder out = new StringBuilder();
        caller.forEach((key, value) -> out.append("&_").append(key).append('=').append(value));
        return out.toString();
    }

    private static String restPost(final String query, final Map<String, Object> caller) throws IOException, InterruptedException {
        final StringBuilder properties = new StringBuilder();
        caller.forEach((key, value) -> properties.append("<property name='%s' value='%s'/>".formatted(key, value)));
        final String body = """
                <query xmlns='http://exist.sourceforge.net/NS/exist' wrap='no'>
                    <text><![CDATA[%s]]></text>
                    <properties>%s</properties>
                </query>""".formatted(query, properties);
        return http(HttpRequest.newBuilder(URI.create(rest())).header("Content-Type", "application/xml")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static String restStored(final String query, final Map<String, Object> caller)
            throws XmlRpcException, IOException, InterruptedException {
        rpc().execute("storeBinary", List.of(query.getBytes(UTF_8), "/db/precedence.xq", "application/xquery", true));
        rpc().execute("setPermissions", List.of("/db/precedence.xq", "rwxr-xr-x"));
        return http(HttpRequest.newBuilder(URI.create(rest() + "/precedence.xq?x=1" + parameters(caller))));
    }

    private static String http(final HttpRequest.Builder request) throws IOException, InterruptedException {
        // HTTP/1.1: an upgrade to HTTP/2 can cancel a request to this server
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            final HttpResponse<String> response = client.send(request
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:".getBytes(UTF_8)))
                    .build(), HttpResponse.BodyHandlers.ofString());
            // a result the method cannot write is an error: that is part of the behaviour recorded here
            return response.statusCode() < 300 ? response.body() : "HTTP " + response.statusCode();
        }
    }
}
