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
package org.exist.storage;

import org.exist.EXistException;
import org.exist.collections.Collection;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.storage.txn.TransactionManager;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.test.TestConstants;
import org.exist.util.LockException;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.XQuery;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Probe, not for merge: does {@code fn:id} on stored documents have any fallback when the ID entries of the
 * value index are missing?
 */
public class IdIndexControlProbeTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String DOC = "/db/test/idctl.xml";

    private static final String XML = """
            <r xml:id="a">
                <c xml:id="b">x</c>
                <c xml:id="c" ref="b"/>
            </r>""";

    @BeforeAll
    static void store() throws EXistException, Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final TransactionManager transact = pool.getTransactionManager();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
                final Txn transaction = transact.beginTransaction();
                final Collection root = broker.getOrCreateCollection(transaction, TestConstants.TEST_COLLECTION_URI)) {
            broker.saveCollection(transaction, root);
            broker.storeDocument(transaction, XmldbURI.create("idctl.xml"), new StringInputSource(XML), MimeType.XML_TYPE, root);
            transact.commit(transaction);
        }
    }

    private static int count(final DBBroker broker, final String query) throws Exception {
        final XQuery xquery = broker.getBrokerPool().getXQueryService();
        final Sequence seq = xquery.execute(broker, query, null);
        return Integer.parseInt(seq.itemAt(0).getStringValue());
    }

    @Test
    void noFallbackWhenTheIdEntriesAreMissing() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final String byId = "count(id('a', doc('" + DOC + "')))";
            final String byAttribute = "count(doc('" + DOC + "')//*[@xml:id = 'a'])";
            final String byIdRef = "count(idref('b', doc('" + DOC + "')))";
            final String withId = "count(element-with-id('b', doc('" + DOC + "')))";

            assertEquals(1, count(broker, byId), "control: fn:id finds the element while the entries exist");
            assertEquals(1, count(broker, withId), "control: fn:element-with-id");
            assertEquals(1, count(broker, byAttribute), "control: the attribute is a node");

            try (final Collection collection = broker.openCollection(TestConstants.TEST_COLLECTION_URI, LockMode.WRITE_LOCK)) {
                broker.getValueIndex().dropIndex(collection);
            }

            final int idAfter = count(broker, byId);
            final int withIdAfter = count(broker, withId);
            final int idrefAfter = count(broker, byIdRef);
            final int attrAfter = count(broker, byAttribute);
            System.out.println("ID-CONTROL fn:id=" + idAfter + " element-with-id=" + withIdAfter + " idref=" + idrefAfter
                    + " attribute-step=" + attrAfter);
            assertEquals(1, attrAfter, "the node is still there");
            assertEquals(0, idAfter, "fn:id has no fallback");
            assertEquals(0, withIdAfter, "fn:element-with-id has no fallback");
        }
    }
}
