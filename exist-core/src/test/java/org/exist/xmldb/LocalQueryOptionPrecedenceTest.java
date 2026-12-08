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

import org.exist.test.ExistXmldbEmbeddedServer;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XQueryService;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the embedded API, an output property the program set on the query service wins over the same
 * option declared by a query.
 */
class LocalQueryOptionPrecedenceTest {

    @RegisterExtension
    static final ExistXmldbEmbeddedServer SERVER = new ExistXmldbEmbeddedServer(false, true, true);

    @ParameterizedTest
    @CsvSource({
            "indent, no, yes, <a><b/></a>",
            "method, xml, text, <a><b/></a>",
            "omit-xml-declaration, yes, no, <a><b/></a>"
    })
    void theServicesPropertyWins(final String name, final String set, final String declared, final String expected) throws XMLDBException {
        final XQueryService service = SERVER.getRoot().getService(XQueryService.class);
        service.setProperty("indent", "no");
        service.setProperty(name, set);

        final String query = """
                declare namespace output = 'http://www.w3.org/2010/xslt-xquery-serialization';
                declare option output:%s '%s';
                <a><b/></a>""".formatted(name, declared);

        final Object content = service.query(query).getResource(0).getContent();

        assertThat(content).isEqualTo(expected);
    }
}
