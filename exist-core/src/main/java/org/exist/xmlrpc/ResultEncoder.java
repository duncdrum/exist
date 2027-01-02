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

import com.evolvedbinary.j8fu.function.ConsumerE;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import javax.xml.transform.OutputKeys;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.EXistException;
import org.exist.Namespaces;
import org.exist.dom.memtree.NodeImpl;
import org.exist.dom.persistent.NodeProxy;
import org.exist.security.Subject;
import org.exist.storage.DBBroker;
import org.exist.storage.serializers.EXistOutputKeys;
import org.exist.storage.serializers.Serializer;
import org.exist.util.serializer.FunctionItemSerializer;
import org.exist.util.serializer.SAXSerializer;
import org.exist.util.serializer.SerializerPool;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.NodeValue;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceIterator;
import org.exist.xquery.value.Type;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.AttributesImpl;

/**
 * Writes the result of a query in the forms the XML-RPC methods return: a page of items, one item, all items in one
 * {@code exist:result} element, or the values of a query response. Which settings apply is decided by
 * {@link QueryResult#settingsFor(Map)}.
 */
final class ResultEncoder {

    private static final Logger LOG = LogManager.getLogger(ResultEncoder.class);
    private static final String EXIST_RESULT_XMLNS_EXIST = "<exist:result xmlns:exist=\"";

    private final DBBroker broker;
    private final Subject user;
    private final QueryResult result;

    ResultEncoder(final DBBroker broker, final Subject user, final QueryResult result) {
        this.broker = broker;
        this.user = user;
        this.result = result;
    }

    /** Up to {@code howmany} items from the 1-based {@code start}, each node as markup and each value in an element. */
    String page(final int howmany, final int start, final Map<String, Object> request)
            throws EXistException, SAXException, XPathException, IOException {
        final Sequence items = result.result;
        if (items.isEmpty()) {
            return emptyResult(request);
        }
        final int count = howmany > items.getItemCount() || howmany == 0 ? items.getItemCount() : howmany;

        if (start < 1 || start > items.getItemCount()) {
            throw new EXistException("start parameter out of range");
        }

        final StringWriter writer = new StringWriter();
        writer.write(EXIST_RESULT_XMLNS_EXIST);
        writer.write(Namespaces.EXIST_NS);
        writer.write("\" hits=\"");
        writer.write(Integer.toString(items.getItemCount()));
        writer.write("\" start=\"");
        writer.write(Integer.toString(start));
        writer.write("\" count=\"");
        writer.write(Integer.toString(count));
        writer.write("\">\n");

        final Properties settings = result.settingsFor(request);
        for (int i = start - 1; i < start - 1 + count; i++) {
            final Item item = items.itemAt(i);
            if (item != null) {
                printItem(item, settings, writer);
            }
        }
        writer.write("\n</exist:result>");
        return writer.toString();
    }

    /** One item: a node as markup, any other item as its text. */
    void item(final Item item, final Map<String, Object> request, final Writer writer)
            throws IOException, SAXException, XPathException {
        final Properties settings = result.settingsFor(request);
        if (Type.subTypeOf(item.getType(), Type.NODE)) {
            final NodeValue node = (NodeValue) item;
            serialize(broker, user, settings, saxSerializer -> saxSerializer.toSAX(node), writer);
        } else {
            writer.write(FunctionItemSerializer.textOf(broker, item, settings, Item::getStringValue));
        }
    }

    /** All items in one element, each value that is not a node in an element naming its type. */
    void all(final Map<String, Object> request, final Writer writer) throws EXistException, SAXException {
        writeAll(request, (String) request.get(OutputKeys.METHOD), true, writer);
    }

    /** All items in one element, as sent in chunks: values are not typed, and the query's method applies to it. */
    void allForChunks(final Map<String, Object> request, final Writer writer) throws EXistException, SAXException {
        writeAll(request, result.serialization.getProperty(OutputKeys.METHOD, (String) request.get(OutputKeys.METHOD)), false, writer);
    }

    /** The values of a query response: a node as the address to retrieve it with, any other item as its text. */
    List<Object> values(@Nullable final Sequence items, final Map<String, Object> request) throws XPathException {
        final Properties settings = result.settingsFor(request);
        final List<Object> values = new ArrayList<>();
        for (final Item next : listed(items)) {
            values.add(Type.subTypeOf(next.getType(), Type.NODE)
                    ? nodeAddress((NodeValue) next)
                    : FunctionItemSerializer.textOf(broker, next, settings, Item::getStringValue));
        }
        return values;
    }

    /** Like {@link #values}, each entry naming its type. */
    List<Map<String, String>> typedValues(@Nullable final Sequence items, final Map<String, Object> request) throws XPathException {
        final Properties settings = result.settingsFor(request);
        final List<Map<String, String>> values = new ArrayList<>();
        for (final Item next : listed(items)) {
            final Map<String, String> entry = Type.subTypeOf(next.getType(), Type.NODE) ? nodeMap(next) : atomicMap(next, settings);
            if (entry != null) {
                values.add(entry);
            }
        }
        return values;
    }

    private static List<Item> listed(@Nullable final Sequence resultSeq) throws XPathException {
        if (resultSeq == null) {
            return List.of();
        }
        final List<Item> items = new ArrayList<>(resultSeq.getItemCount());
        for (final SequenceIterator i = resultSeq.iterate(); i.hasNext(); ) {
            items.add(i.nextItem());
        }
        return items;
    }

    /**
     * The method decides what the {@code exist:result} element itself becomes, so it is not taken from the query
     * request or, unchunked, from the query.
     */
    private void writeAll(final Map<String, Object> request, @Nullable final String method, final boolean typedValues,
            final Writer writer) throws EXistException, SAXException {
        final Properties wrapper = result.settingsFor(request);
        wrapper.remove(OutputKeys.METHOD);
        if (method != null) {
            wrapper.setProperty(OutputKeys.METHOD, method);
        }
        final SAXSerializer handler = (SAXSerializer) SerializerPool.getInstance().borrowObject(SAXSerializer.class);
        try {
            handler.setOutput(writer, wrapper);
            handler.startDocument();
            handler.startPrefixMapping("exist", Namespaces.EXIST_NS);
            if (typedValues) {
                handler.startPrefixMapping("xs", Namespaces.SCHEMA_NS);
            }
            final AttributesImpl attribs = new AttributesImpl();
            attribs.addAttribute("", "hitCount", "hitCount", "CDATA", Integer.toString(result.result.getItemCount()));
            handler.startElement(Namespaces.EXIST_NS, "result", "exist:result", attribs);
            final Properties valueSettings = result.settingsFor(request);
            try {
                for (final SequenceIterator i = result.result.iterate(); i.hasNext(); ) {
                    writeMember(i.nextItem(), typedValues, valueSettings, handler);
                }
            } catch (final XPathException e) {
                throw new EXistException(e);
            }
            handler.endElement(Namespaces.EXIST_NS, "result", "exist:result");
            if (typedValues) {
                handler.endPrefixMapping("xs");
            }
            handler.endPrefixMapping("exist");
            handler.endDocument();
        } finally {
            SerializerPool.getInstance().returnObject(handler);
        }
    }

    private void writeMember(final Item item, final boolean typedValues,
            final Properties valueProps, final SAXSerializer handler) throws SAXException, XPathException {
        if (Type.subTypeOf(item.getType(), Type.NODE)) {
            item.toSAX(broker, handler, null);
            return;
        }

        if (typedValues) {
            final AttributesImpl typeAttr = new AttributesImpl();
            typeAttr.addAttribute("", "type", "type", "CDATA", Type.getTypeName(item.getType()));
            handler.startElement(Namespaces.EXIST_NS, "value", "exist:value", typeAttr);
        }
        final char[] value = FunctionItemSerializer.textOf(broker, item, valueProps, Item::toString).toCharArray();
        handler.characters(value, 0, value.length);
        if (typedValues) {
            handler.endElement(Namespaces.EXIST_NS, "value", "exist:value");
        }
    }

    private void printItem(final Item item, final Properties settings, final Writer writer) throws IOException, SAXException, XPathException {
        if (item.getType() == Type.ELEMENT || item.getType() == Type.DOCUMENT) {
            final NodeValue node = (NodeValue) item;
            serialize(broker, user, settings, saxSerializer -> saxSerializer.toSAX(node), writer);
        } else {
            writer.write("<exist:value type=\"");
            writer.write(Type.getTypeName(item.getType()));
            writer.write("\">");
            writer.write(escapeText(FunctionItemSerializer.textOf(broker, item, settings, Item::getStringValue)));
            writer.write("</exist:value>");
        }
    }

    private static String emptyResult(final Map<String, Object> properties) {
        final StringBuilder buf = new StringBuilder();
        final String opt = (String) properties.get(OutputKeys.OMIT_XML_DECLARATION);
        if (opt == null || "no".equalsIgnoreCase(opt)) {
            buf.append("<?xml version=\"1.0\"?>\n");
        }
        buf.append(EXIST_RESULT_XMLNS_EXIST).append(Namespaces.EXIST_NS).append("\" ");
        buf.append("hitCount=\"0\"/>");
        return buf.toString();
    }

    /** A node as the document and node id it can be retrieved with. */
    private static List<String> nodeAddress(final NodeValue node) {
        if (node.getImplementationType() == NodeValue.PERSISTENT_NODE) {
            final NodeProxy p = (NodeProxy) node;
            return List.of(p.getOwnerDocument().getURI().toString(), p.getNodeId().toString());
        }
        return List.of("temp_xquery/" + node.hashCode(), String.valueOf(((NodeImpl) node).getNodeNumber()));
    }

    private static @Nullable Map<String, String> nodeMap(final Item item) {
        final Map<String, String> result;

        if (item instanceof NodeValue value &&
                value.getImplementationType() == NodeValue.PERSISTENT_NODE) {
            final NodeProxy p = (NodeProxy) item;

            result = new HashMap<>();
            result.put("type", Type.getTypeName(p.getType()));
            result.put("docUri", p.getOwnerDocument().getURI().toString());
            result.put("nodeId", p.getNodeId().toString());

        } else if (item instanceof NodeImpl ni) {

            result = new HashMap<>();
            result.put("type", Type.getTypeName(ni.getType()));
            result.put("docUri", "temp_xquery/" + item.hashCode());
            result.put("nodeId", String.valueOf(ni.getNodeNumber()));
        } else {
            LOG.error("Omitting from results, unsure how to process: {}", item.getClass());
            result = null;
        }

        return result;
    }

    private Map<String, String> atomicMap(final Item item, final Properties settings) throws XPathException {
        final Map<String, String> result = new HashMap<>();

        final int type = item.getType();
        result.put("type", Type.getTypeName(type));
        result.put("value", FunctionItemSerializer.textOf(broker, item, settings, Item::getStringValue));

        return result;
    }

    private static String escapeText(final String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#xD;");
    }

    static void serialize(final DBBroker broker, final Subject user, final Properties properties, final ConsumerE<Serializer, SAXException> toSaxFunction, final Writer writer) throws SAXException, IOException {
        if (!properties.containsKey(OutputKeys.OMIT_XML_DECLARATION)) {
            final String omitXmlDeclaration = broker.getConfiguration().getProperty(Serializer.OMIT_XML_DECLARATION_ATTRIBUTE, "yes");
            properties.setProperty(OutputKeys.OMIT_XML_DECLARATION, omitXmlDeclaration);
        }

        if (!properties.containsKey(EXistOutputKeys.OUTPUT_DOCTYPE)) {
            final String outputDocType = broker.getConfiguration().getProperty(Serializer.PROPERTY_OUTPUT_DOCTYPE, "yes");
            properties.setProperty(EXistOutputKeys.OUTPUT_DOCTYPE, outputDocType);
        }

        final Serializer serializer = broker.borrowSerializer();

        SAXSerializer saxSerializer = null;
        try {
            serializer.setUser(user);
            serializer.setProperties(properties);
            saxSerializer = (SAXSerializer) SerializerPool.getInstance().borrowObject(SAXSerializer.class);

            saxSerializer.setOutput(writer, properties);
            serializer.setSAXHandlers(saxSerializer, saxSerializer);

            toSaxFunction.accept(serializer);

            writer.flush();
        } finally {
            if (saxSerializer != null) {
                SerializerPool.getInstance().returnObject(saxSerializer);
            }
            broker.returnSerializer(serializer);
        }
    }
}
