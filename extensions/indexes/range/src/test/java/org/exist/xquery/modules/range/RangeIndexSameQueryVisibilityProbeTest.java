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
package org.exist.xquery.modules.range;

import org.exist.collections.Collection;
import org.exist.collections.CollectionConfigurationManager;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

/**
 * Probe, not for merge: does the Lucene-based range index give read-your-writes inside one query, as the legacy
 * value index does for {@code fn:id}? Prints a table.
 */
public class RangeIndexSameQueryVisibilityProbeTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String CONFIG = """
            <collection xmlns="http://exist-db.org/collection-config/1.0">
                <index>
                    <range>
                        <create qname="@k" type="xs:string"/>
                    </range>
                </index>
            </collection>""";

    private static final String SYSTEM = """
            import module namespace system = 'http://exist-db.org/xquery/system';
            declare namespace stats = 'http://exist-db.org/xquery/profiling';
            """;

    @BeforeAll
    static void config() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
                final Txn txn = pool.getTransactionManager().beginTransaction()) {
            final Collection col = broker.getOrCreateCollection(txn, XmldbURI.create("/db/idrange"));
            broker.saveCollection(txn, col);
            final CollectionConfigurationManager mgr = pool.getConfigurationManager();
            mgr.addConfiguration(txn, broker, col, CONFIG);
            pool.getTransactionManager().commit(txn);
        }
    }

    private static void store(final String name, final String xml) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
                final Txn txn = pool.getTransactionManager().beginTransaction();
                final Collection col = broker.getOrCreateCollection(txn, XmldbURI.create("/db/idrange"))) {
            broker.storeDocument(txn, XmldbURI.create(name), new StringInputSource(xml), MimeType.XML_TYPE, col);
            pool.getTransactionManager().commit(txn);
        }
    }

    private static String run(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final Sequence seq = xquery.execute(broker, xquery.compile(new XQueryContext(pool), query), null);
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.getItemCount(); i++) {
                sb.append(i == 0 ? "" : " ").append(seq.itemAt(i).getStringValue());
            }
            return sb.toString();
        }
    }

    private static String counts(final String optimize, final String... keys) {
        final StringBuilder sb = new StringBuilder("declare option exist:optimize '").append(optimize).append("'; string-join((");
        for (int i = 0; i < keys.length; i++) {
            sb.append(i == 0 ? "" : ", ").append("string(count(collection('/db/idrange')//n[@k = '").append(keys[i]).append("']))");
        }
        return sb.append("), ' ')").toString();
    }

    private static void kase(final String tag, final String update, final String... keysAsked) throws Exception {
        for (final String mode : new String[] {"yes", "no"}) {
            final String k0 = tag + mode + "0";
            final String k1 = tag + mode + "1";
            store(tag + mode + ".xml", "<r><n k=\"" + k0 + "\"/></r>");
            final String d = "doc('/db/idrange/" + tag + mode + ".xml')";
            final String u = update.replace("DOC", d).replace("K0", k0).replace("K1", k1);
            final String[] keys = new String[keysAsked.length];
            for (int i = 0; i < keys.length; i++) {
                keys[i] = keysAsked[i].replace("K0", k0).replace("K1", k1);
            }
            final String sameQuery = counts(mode, keys).replace("string-join((", "let $u := " + u + " return string-join((");
            final String same = run(sameQuery);
            final String after = run(counts(mode, keys));
            System.out.println("RANGE-VIS optimizer=" + mode + " " + tag + " same-query=" + same + " after=" + after);
        }
    }

    @Test
    void sameQueryVisibility() throws Exception {
        run(SYSTEM + "system:clear-trace(), system:enable-tracing(true(), false())");
        kase("ins", "update insert <n k=\"K1\"/> into DOC/r", "K0", "K1");
        kase("val", "update value DOC/r/n/@k with 'K1'", "K0", "K1");
        kase("del", "update delete DOC/r/n", "K0");
        kase("rep", "update replace DOC/r/n with <n k=\"K1\"/>", "K0", "K1");
        System.out.println("RANGE-VIS trace OPTIMIZED new-range = "
                + run(SYSTEM + "count(system:trace()//stats:index[@type = 'new-range'][@optimization-level = 'OPTIMIZED'])"));
        run(SYSTEM + "system:enable-tracing(false())");
    }
}
