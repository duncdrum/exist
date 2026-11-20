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
 * Probe, not for merge: when does {@code fn:id} see an ID change made by an update, on stored documents?
 */
public class IdIndexUpdateVisibilityProbeTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String XML = """
            <r xml:id="a">
                <c xml:id="b">x</c>
                <c xml:id="c"/>
            </r>""";

    private static void store(final String name) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final TransactionManager transact = pool.getTransactionManager();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
                final Txn transaction = transact.beginTransaction();
                final Collection root = broker.getOrCreateCollection(transaction, TestConstants.TEST_COLLECTION_URI)) {
            broker.saveCollection(transaction, root);
            broker.storeDocument(transaction, XmldbURI.create(name), new StringInputSource(XML), MimeType.XML_TYPE, root);
            transact.commit(transaction);
        }
    }

    private static String run(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final Sequence seq = xquery.execute(broker, query, null);
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.getItemCount(); i++) {
                sb.append(i == 0 ? "" : " ").append(seq.itemAt(i).getStringValue());
            }
            return sb.toString();
        }
    }

    private static String doc(final String name) {
        return "doc('/db/test/" + name + "')";
    }

    private static String ids(final String name, final String... ids) {
        final StringBuilder sb = new StringBuilder("string-join((");
        for (int i = 0; i < ids.length; i++) {
            sb.append(i == 0 ? "" : ", ").append("string(count(id('").append(ids[i]).append("', ").append(doc(name)).append(")))");
        }
        return sb.append("), ' ')").toString();
    }

    @Test
    void insertValueDelete() throws Exception {
        store("iv1.xml");
        final String d = doc("iv1.xml");
        System.out.println("ID-VIS base          a b c z      = " + run(ids("iv1.xml", "a", "b", "c", "z")));
        final String sameInsert = "let $u := update insert <n xml:id=\"z\"/> into " + d + "/r return string(count(id('z', " + d + ")))";
        System.out.println("ID-VIS same query insert, id(z)   = " + run(sameInsert));
        System.out.println("ID-VIS after insert  a b c z      = " + run(ids("iv1.xml", "a", "b", "c", "z")));

        store("iv2.xml");
        final String d2 = doc("iv2.xml");
        final String sameValue = "let $u := update value " + d2 + "/r/@xml:id with 'a2' return string-join((string(count(id('a', " + d2 + "))), string(count(id('a2', " + d2 + ")))), ' ')";
        System.out.println("ID-VIS same query value, id(a) id(a2) = " + run(sameValue));
        System.out.println("ID-VIS after value   a a2         = " + run(ids("iv2.xml", "a", "a2")));

        store("iv3.xml");
        final String d3 = doc("iv3.xml");
        final String sameDelete = "let $u := update delete " + d3 + "//c[@xml:id = 'b'] return string(count(id('b', " + d3 + ")))";
        System.out.println("ID-VIS same query delete, id(b)   = " + run(sameDelete));
        System.out.println("ID-VIS after delete  b c          = " + run(ids("iv3.xml", "b", "c")));

        store("iv4.xml");
        final String d4 = doc("iv4.xml");
        final String sameReplace = "let $u := update replace " + d4 + "//c[@xml:id = 'b'] with <c xml:id=\"b9\"/> return string-join((string(count(id('b', " + d4 + "))), string(count(id('b9', " + d4 + ")))), ' ')";
        System.out.println("ID-VIS same query replace, id(b) id(b9) = " + run(sameReplace));
        System.out.println("ID-VIS after replace b b9         = " + run(ids("iv4.xml", "b", "b9")));
    }
}
