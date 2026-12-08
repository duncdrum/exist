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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.net.MalformedURLException;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Maps returned by the XML-RPC methods that the XML:DB API does not use.
 */
class FunctionItemRpcResultTest {

    @RegisterExtension
    static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true);

    private static final byte[] QUERY = "map { 'prop1' : 'value 1' }".getBytes(UTF_8);
    private static final String ADAPTIVE = "map{\"prop1\":\"value 1\"}";

    @Test
    void query() throws XmlRpcException, MalformedURLException {
        final byte[] result = (byte[]) client().execute("query", List.of(QUERY, 1, 1, new HashMap<>()));
        final String xml = new String(result, UTF_8);
        assertThat(xml).containsAnyOf("map{&quot;prop1&quot;:&quot;value 1&quot;}", ADAPTIVE);
    }

    @Test
    void queryEscapesAString() throws XmlRpcException, MalformedURLException {
        final byte[] query = "'a &lt; b &amp; c'".getBytes(UTF_8);
        final byte[] result = (byte[]) client().execute("query", List.of(query, 1, 1, new HashMap<>()));
        final String xml = new String(result, UTF_8);
        assertThat(xml).contains(">a &lt; b &amp; c</exist:value>");
    }

    @Test
    void queryFollowsTheOptionsOfTheQuery() throws XmlRpcException, MalformedURLException {
        final byte[] query = """
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "json";
                map { 'a' : 1 }""".getBytes(UTF_8);
        final byte[] result = (byte[]) client().execute("query", List.of(query, 1, 1, new HashMap<>()));
        final String xml = new String(result, UTF_8);
        assertThat(xml).contains(">{\"a\":1}</exist:value>");
    }

    @Test
    void queryKeepsACarriageReturn() throws XmlRpcException, MalformedURLException {
        final byte[] query = "'a&#13;b'".getBytes(UTF_8);
        final byte[] result = (byte[]) client().execute("query", List.of(query, 1, 1, new HashMap<>()));
        final String xml = new String(result, UTF_8);
        assertThat(xml).contains(">a&#xD;b</exist:value>");
    }

    @Test
    void queryP() throws XmlRpcException, MalformedURLException {
        final Map<?, ?> response = (Map<?, ?>) client().execute("queryP", List.of(QUERY, new HashMap<>()));
        assertThat(((Object[]) response.get("results"))[0]).isEqualTo(ADAPTIVE);
    }

    @Test
    void retrieve() throws XmlRpcException, MalformedURLException {
        final XmlRpcClient client = client();
        final byte[] result = (byte[]) client.execute("retrieve", List.of(resultId(client), 0, new HashMap<>()));
        assertThat(new String(result, UTF_8)).isEqualTo(ADAPTIVE);
    }

    @Test
    void retrieveFirstChunk() throws XmlRpcException, MalformedURLException {
        final XmlRpcClient client = client();
        final Map<?, ?> chunk = (Map<?, ?>) client.execute("retrieveFirstChunk", List.of(resultId(client), 0, new HashMap<>()));
        assertThat(new String((byte[]) chunk.get("data"), UTF_8)).isEqualTo(ADAPTIVE);
    }

    @Test
    void retrieveAll() throws XmlRpcException, MalformedURLException {
        final XmlRpcClient client = client();
        final byte[] result = (byte[]) client.execute("retrieveAll", List.of(resultId(client), new HashMap<>()));
        final String xml = new String(result, UTF_8);
        assertThat(xml).containsAnyOf("map{&quot;prop1&quot;:&quot;value 1&quot;}", ADAPTIVE);
    }

    private static int resultId(final XmlRpcClient client) throws XmlRpcException {
        final Map<?, ?> response = (Map<?, ?>) client.execute("queryPT", List.of(QUERY, new HashMap<>()));
        return (Integer) response.get("id");
    }

    private static XmlRpcClient client() throws MalformedURLException {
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
