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
package org.exist.client;

import org.easymock.EasyMock;
import org.exist.xmldb.EXistResource;
import org.exist.test.ExistWebServer;
import org.exist.xmldb.XmldbURI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.XMLResource;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.InvocationTargetException;
import java.net.URISyntaxException;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A document window keeps working when the client moves to another collection.
 */
class ClientWindowCollectionTest {

    @RegisterExtension
    static final ExistWebServer SERVER = new ExistWebServer(true, false, true, true);

    private InteractiveClient client;

    @BeforeEach
    void connect() throws XMLDBException, URISyntaxException {
        client = new InteractiveClient(CommandlineOptions.parse(new String[0]));
        client.frame = EasyMock.createNiceMock(ClientFrame.class);
        client.properties.setProperty(InteractiveClient.URI, "xmldb:exist://localhost:" + SERVER.getPort() + "/xmlrpc");
        client.properties.setProperty(InteractiveClient.USER, "admin");
        client.properties.setProperty(InteractiveClient.PASSWORD, "");
        client.connect();
        // the same document name in two collections
        for (final String name : new String[]{"a", "b"}) {
            client.process("mkcol " + name);
            client.process("cd " + name);
            final XMLResource document = client.getCollection().createResource("1.xml", XMLResource.class);
            document.setContent("<in-" + name + "/>");
            client.getCollection().storeResource(document);
            client.process("cd /db");
        }
        client.process("cd /db/a");
    }

    @AfterEach
    void removeCollections() {
        client.process("cd /db");
        client.process("rmcol a");
        client.process("rmcol b");
    }

    /** Runs without a display too; the window test below does not. */
    @Test
    void theHandleOfAWindowOutlivesAChangeOfCollection() throws XMLDBException {
        try (Collection window = client.openCurrentCollection()) {
            client.process("cd /db/b");

            assertThat(window.isOpen()).isTrue();
            assertThat(window.getName()).isEqualTo("/db/a");
            assertThat(window.listResources()).containsExactly("1.xml");
        }
    }

    @Test
    void aDocumentWindowStaysOnItsCollection() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        final XmldbURI name = XmldbURI.create("1.xml");
        final DocumentView view = new DocumentView(client, name, client.retrieve(name), client.properties);
        try {
            client.process("cd /db/b");

            view.resource.setContent("<saved/>");
            view.collection.storeResource(view.resource);
            final AtomicReference<String> reloaded = new AtomicReference<>();
            onSwingThread(() -> {
                view.refresh();
                reloaded.set(view.text.getText());
            });

            assertThat(view.collection.getName()).isEqualTo("/db/a");
            assertThat(reloaded.get()).contains("<saved/>");
        } finally {
            view.dispose();
        }
    }

    @Test
    void aWindowKeepsItsOwnCollectionWhateverContextItPicks() throws XMLDBException {
        final Collection home = client.openCurrentCollection();
        final WindowCollections handles = new WindowCollections(client, home);

        handles.select("/db/b");
        final Collection context = handles.context();
        handles.select("/db/missing");

        assertThat(handles.home().getName()).isEqualTo("/db/a");
        assertThat(handles.context().getName()).isEqualTo("/db/b");

        handles.close();
        assertThat(home.isOpen()).isFalse();
        assertThat(context.isOpen()).isFalse();
    }

    @Test
    void theHandleOfAWindowHasTheClientsSettings() throws XMLDBException {
        client.process("set expand-xincludes=no");

        try (Collection window = client.openCurrentCollection()) {
            assertThat(window.getProperty("expand-xincludes")).isEqualTo("no");
        }
    }

    @Test
    void aQueryWindowSavesWhereItLoadedWhateverItsContext() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        final BinaryResource query = client.getCollection().createResource("q.xq", BinaryResource.class);
        ((EXistResource) query).setMimeType("application/xquery");
        query.setContent("1".getBytes(UTF_8));
        client.getCollection().storeResource(query);
        final QueryDialog dialog = new QueryDialog(client, client.openCurrentCollection(),
                client.retrieve(XmldbURI.create("q.xq")), client.properties);
        try {
            dialog.selectContext("/db/b");
            dialog.saveToDb("2");
            // a collection that is gone leaves the context as it was, and the window still closes
            dialog.selectContext("/db/missing");
            dialog.release();

            client.process("cd /db/b");
            assertThat(client.getCollection().listResources()).containsExactly("1.xml");
            client.process("cd /db/a");
            assertThat((byte[]) client.getCollection().getResource("q.xq").getContent()).asString(UTF_8).isEqualTo("2");
        } finally {
            dialog.dispose();
        }
    }

    private interface WindowAction {
        void run() throws XMLDBException;
    }

    private static void onSwingThread(final WindowAction action) throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            try {
                action.run();
            } catch (final XMLDBException e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
