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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XMLResource;
import org.xmldb.api.modules.XQueryService;

import javax.xml.transform.OutputKeys;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Maps through the SAX accessor of an embedded resource. A remote resource parses its content as XML there, which no
 * value that is not a node can pass.
 */
class LocalFunctionItemResultTest {

    @RegisterExtension
    static final ExistXmldbEmbeddedServer SERVER = new ExistXmldbEmbeddedServer(false, true, true);

    @Test
    void isSentToASaxHandlerAsText() throws XMLDBException {
        final XQueryService service = SERVER.getRoot().getService(XQueryService.class);
        service.setProperty(OutputKeys.INDENT, "no");
        final XMLResource resource = (XMLResource) service.query("map { 'prop1' : 'value 1' }").getResource(0);
        final StringBuilder text = new StringBuilder();
        resource.getContentAsSAX(new DefaultHandler() {
            @Override
            public void characters(final char[] ch, final int start, final int length) throws SAXException {
                text.append(ch, start, length);
            }
        });
        assertThat(text.toString()).isEqualTo("map{\"prop1\":\"value 1\"}");
    }
}
