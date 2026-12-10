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
package org.exist.util.serializer;

import com.evolvedbinary.j8fu.function.FunctionE;
import org.exist.storage.DBBroker;
import org.exist.storage.serializers.EXistOutputKeys;
import org.exist.xquery.Expression;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Type;
import org.xml.sax.SAXException;

import javax.xml.transform.OutputKeys;
import java.io.IOException;
import java.io.StringWriter;
import java.util.List;
import java.util.Properties;

/**
 * The text a client of the XML:DB or XML-RPC API gets for a map, an array or another function item. These have no
 * string value, so they are serialized: with the JSON method if that is asked for, with the adaptive method otherwise.
 */
public final class FunctionItemSerializer {

    private static final String JSON = "json";
    private static final String ADAPTIVE = "adaptive";

    /** The serialization settings that change the text of a function item. A remote client has to send them. */
    public static final List<String> SETTINGS = List.of(
            OutputKeys.METHOD,
            OutputKeys.INDENT,
            OutputKeys.OMIT_XML_DECLARATION,
            EXistOutputKeys.INDENT_SPACES,
            EXistOutputKeys.ITEM_SEPARATOR,
            EXistOutputKeys.INSERT_FINAL_NEWLINE,
            EXistOutputKeys.ALLOW_DUPLICATE_NAMES,
            EXistOutputKeys.JSONP,
            EXistOutputKeys.JSON_ARRAY_OUTPUT,
            EXistOutputKeys.JSON_IGNORE_WHITESPACE_TEXT_NODES,
            EXistOutputKeys.JSON_NODE_OUTPUT_METHOD,
            EXistOutputKeys.JSON_OUTPUT_NS_PREFIX,
            EXistOutputKeys.JSON_PREFIX_ATTRIBUTES);

    private FunctionItemSerializer() {
    }

    /**
     * @param item the item
     *
     * @return true if the item is a map, an array or another function item
     */
    public static boolean isFunctionItem(final Item item) {
        return Type.subTypeOf(item.getType(), Type.FUNCTION);
    }

    /**
     * The one rule for the text of a result item that is not a node: a function item is serialized, any other item is
     * written as the caller writes it.
     *
     * @param broker the broker
     * @param item the item
     * @param outputProperties the serialization properties, used for function items only
     * @param otherwise the text of an item that is not a function item
     *
     * @return the text of the item
     *
     * @throws XPathException if the item cannot be serialized, or has no text
     */
    public static String textOf(final DBBroker broker, final Item item, final Properties outputProperties,
            final FunctionE<Item, String, XPathException> otherwise) throws XPathException {
        return isFunctionItem(item) ? serialize(broker, item, outputProperties) : otherwise.apply(item);
    }

    /**
     * @param broker the broker
     * @param item a function item
     * @param outputProperties the serialization properties; any method other than JSON means adaptive
     *
     * @return the serialized item
     *
     * @throws XPathException if the item cannot be serialized
     */
    public static String serialize(final DBBroker broker, final Item item, final Properties outputProperties) throws XPathException {
        final Properties properties = new Properties();
        outputProperties.stringPropertyNames()
                .forEach(name -> properties.setProperty(name, outputProperties.getProperty(name)));
        properties.setProperty(OutputKeys.METHOD,
                JSON.equals(outputProperties.getProperty(OutputKeys.METHOD)) ? JSON : ADAPTIVE);

        try (final StringWriter writer = new StringWriter()) {
            new XQuerySerializer(broker, properties, writer).serialize(item.toSequence());
            return writer.toString();
        } catch (final SAXException | IOException e) {
            throw new XPathException((Expression) null, e.getMessage(), e);
        }
    }
}
