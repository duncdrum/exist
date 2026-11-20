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

import org.exist.storage.journal.Journal;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Probe, not for merge: the same ID operations on the base build and on the prototype, printed as "ID-MATRIX label = result"
 * lines; the two outputs are compared by diff (the base build is the oracle).
 */
public class IdIndexMatrixProbeTest {

    private static final Path DATA_DIR;

    private static final Properties PROPERTIES = new Properties();

    static {
        try {
            DATA_DIR = Files.createTempDirectory("id-matrix");
        } catch (final java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        PROPERTIES.put(BrokerPool.PROPERTY_DATA_DIR, DATA_DIR);
        PROPERTIES.put(Journal.PROPERTY_RECOVERY_JOURNAL_DIR, DATA_DIR);
    }

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(PROPERTIES, true, false);

    private static final String PLAIN = "<r xml:id=\"a\"><c xml:id=\" b \"/><c xml:id=\"c\"/></r>";

    private static final String REPLACED = "<r xml:id=\"a2\"><c xml:id=\"b\"/><c xml:id=\"c2\"/></r>";

    private static final String DTD = """
            <!DOCTYPE r [<!ELEMENT r (c*)><!ELEMENT c EMPTY><!ATTLIST c id ID #IMPLIED ref IDREF #IMPLIED refs IDREFS #IMPLIED>]>
            <r><c id="x"/><c id="y" ref="x" refs="x y"/></r>""";

    private static String run(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final String prolog = "import module namespace xmldb = 'http://exist-db.org/xquery/xmldb'; ";
            final Sequence seq = xquery.execute(broker, xquery.compile(new XQueryContext(pool), prolog + query), null);
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seq.getItemCount(); i++) {
                sb.append(i == 0 ? "" : " ").append(seq.itemAt(i).getStringValue());
            }
            return sb.toString();
        }
    }

    private static String ids(final String collection, final String... idValues) {
        final StringBuilder sb = new StringBuilder("string-join((");
        boolean first = true;
        for (final String id : idValues) {
            sb.append(first ? "" : ", ").append("'").append(id).append("=' || count(for $d in collection('").append(collection)
                    .append("') return id('").append(id).append("', $d)) || '/' || count(for $d in collection('").append(collection)
                    .append("') return idref('").append(id).append("', $d))");
            first = false;
        }
        return sb.append("), ' ')").toString();
    }

    private static void snap(final String label, final String collection) throws Exception {
        System.out.println("ID-MATRIX " + label + " = " + run(ids(collection, "a", "b", "c", "a2", "c2", "x", "y")));
    }

    @Test
    void matrix() throws Exception {
        run("xmldb:create-collection('/db', 'm')");
        run("xmldb:store('/db/m', 'd1.xml', '" + PLAIN + "', 'application/xml')");
        run("xmldb:store('/db/m', 'd2.xml', '" + DTD.replace("'", "''") + "', 'application/xml')");
        snap("1 stored", "/db/m");

        run("xmldb:store('/db/m', 'd1.xml', '" + REPLACED + "', 'application/xml')");
        snap("2 document replaced", "/db/m");

        run("xmldb:create-collection('/db', 'm2')");
        run("xmldb:copy-collection('/db/m', '/db/m2')");
        snap("3a copy, source", "/db/m");
        snap("3b copy, target", "/db/m2");

        run("xmldb:rename('/db/m2', 'm3')");
        snap("4 moved", "/db/m3");

        run("xmldb:remove('/db/m', 'd2.xml')");
        snap("5 resource removed", "/db/m");

        run("xmldb:reindex('/db/m')");
        snap("6 reindexed", "/db/m");

        existEmbeddedServer.restart(false);
        snap("7a after restart, m", "/db/m");
        snap("7b after restart, m3", "/db/m3");

        run("xmldb:remove('/db/m3')");
        run("xmldb:create-collection('/db', 'm3')");
        run("xmldb:store('/db/m3', 'e.xml', '<r xml:id=\"z\"/>', 'application/xml')");
        snap("8 collection removed and recreated", "/db/m3");
        System.out.println("ID-MATRIX 8z = " + run("count(for $d in collection('/db/m3') return id('z', $d))") + " a-in-m3 = " + run("count(for $d in collection('/db/m3') return id('a2', $d))"));
        System.out.println("ID-MATRIX values.dbx bytes = " + Files.size(DATA_DIR.resolve("values.dbx")));
        assertTrue(true);
    }
}
