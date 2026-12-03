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
package org.exist.indexing.range;

import org.apache.lucene.util.BytesRefBuilder;
import org.exist.dom.persistent.ElementImpl;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.NewArrayNodeSet;
import org.exist.dom.persistent.NodeHandle;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.IStoredNode;
import org.exist.dom.persistent.AttrImpl;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.QName;
import org.exist.dom.persistent.AbstractCharacterData;
import org.exist.dom.persistent.NodeProxy;
import org.exist.dom.persistent.VirtualNodeSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.automaton.TooComplexToDeterminizeException;
import org.exist.collections.Collection;
import org.exist.indexing.*;
import org.exist.indexing.StreamListener.ReindexMode;
import org.exist.indexing.range.conversion.TypeConverter;
import org.exist.indexing.lucene.BinaryTokenStream;
import org.exist.indexing.lucene.LuceneFieldNames;
import org.exist.indexing.lucene.LuceneUtil;
import org.exist.numbering.NodeId;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.DBBroker;
import org.exist.storage.ElementValue;
import org.exist.storage.IndexSpec;
import org.exist.storage.NodePath;
import org.exist.storage.NodePath2;
import org.exist.storage.btree.DBException;
import org.exist.storage.txn.Txn;
import org.exist.util.ByteConversion;
import org.exist.util.DatabaseConfigurationException;
import org.exist.util.LockException;
import org.exist.util.Occurrences;
import org.exist.xquery.*;
import org.exist.xquery.modules.range.RangeQueryRewriter;
import org.exist.xquery.value.*;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import java.util.function.Function;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_ADDRESS;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_NODE_ID;

/**
 * The main worker class for the range index.
 *
 * @author Wolfgang Meier
 */
public class RangeIndexWorker implements OrderedValuesIndex, QNamedKeysIndex {

    /**
     * The axis that asks {@link #query} for the hits on the context nodes themselves: a hit counts only when its own
     * node is one of the context nodes. {@link NodeSet#ANCESTOR} also returns a context node through a match below it.
     */
    public static final int SELF = -1;

    private static final Logger LOG = LogManager.getLogger(RangeIndexWorker.class);

    private static Set<String> LOAD_FIELDS = new TreeSet<>();
    static {
        LOAD_FIELDS.add(FIELD_DOC_ID);
        LOAD_FIELDS.add(FIELD_NODE_ID);
    }

    /**
     * A term for a log line: its text if the bytes are UTF-8, the raw bytes if they are not, as the sort keys of an ICU
     * collation are.
     */
    private static String safeBytesRefToDisplay(BytesRef ref) {
        return ref == null ? "null" : Term.toString(ref);
    }

    private final RangeIndex index;
    private final DBBroker broker;
    private DocumentImpl currentDoc;
    private ReindexMode mode = ReindexMode.STORE;
    private List<RangeIndexDoc> nodesToWrite;
    private Set<NodeId> nodesToRemove = null;
    private RangeIndexConfig config = null;
    private RangeIndexListener listener = new RangeIndexListener();
    private Deque<TextCollector> contentStack = null;
    private int cachedNodesSize = 0;

    private int maxCachedNodesSize = 4096 * 1024;

    public RangeIndexWorker(RangeIndex index, DBBroker broker) {
        this.index = index;
        this.broker = broker;
    }

    public Query toQuery(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs) throws XPathException {
        return toQuery(field, qname, content, operator, docs, 0, false);
    }

    /**
     * @param xpathSyntax for {@link RangeIndex.Operator#MATCH}: whether the pattern is an fn:matches pattern, in
     *     XPath's regular-expression syntax, rewritten to the index; otherwise it is a range:matches pattern, in
     *     Lucene's syntax
     */
    public Query toQuery(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs, int matchFlags,
            boolean xpathSyntax) throws XPathException {
        // one key gives one query
        final IndexedKey key = indexedKey(field, qname, content, operator, docs, matchFlags, xpathSyntax);
        return LongTexts.queries(field, List.of(key), operator, IndexSearcher.getMaxClauseCount()).getFirst();
    }

    /**
     * The queries for the nodes that one of the keys matches with the operator: one query of a few clauses however many
     * keys there are ({@link IndexedKey#anyOf}), or several if one would still be larger than Lucene allows
     * ({@link IndexedKey#anyOfInParts}); the nodes they find together are the answer.
     *
     * @param xpathSyntax see {@link #toQuery(String, QName, AtomicValue, RangeIndex.Operator, DocumentSet, int, boolean)}
     */
    List<Query> keysQueries(final String field, final QName qname, final AtomicValue[] keys, final RangeIndex.Operator operator,
            final DocumentSet docs, final int matchFlags, final boolean xpathSyntax) throws XPathException {
        final List<IndexedKey> indexedKeys = new ArrayList<>(keys.length);
        for (final AtomicValue key : keys) {
            indexedKeys.add(indexedKey(field, qname, key, operator, docs, matchFlags, xpathSyntax));
        }
        return LongTexts.queries(field, indexedKeys, operator, IndexSearcher.getMaxClauseCount());
    }

    /**
     * The key as the index holds it for the operator.
     */
    private IndexedKey indexedKey(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs,
            int matchFlags, boolean xpathSyntax) throws XPathException {
        if (LuceneFieldNames.isRawTextField(field)) {
            // the text as written: no converter, no case or whitespace treatment, no analyzer of a configuration
            return rawTextKey(field, content, operator);
        }
        // a converter defines what the index holds for a text, so the key goes through it as the stored text did;
        // a pattern is not text
        final TypeConverter converter = operator == RangeIndex.Operator.MATCH
                ? null
                : getTypeConverter(qname, field, docs);
        if (converter == null) {
            return keyOfContent(field, qname, content, operator, docs, matchFlags, xpathSyntax);
        }
        final Field converted = converter.toField(field, content.getStringValue());
        if (converted == null) {
            return new IndexedKey.Absent();
        }
        final NumericKey point = NumericKey.of(converted);
        if (point != null) {
            return IndexedKey.point(point);
        }
        final AtomicValue text = converted.stringValue() != null
                ? new StringValue(converted.stringValue())
                : content;
        return keyOfContent(field, qname, text, operator, docs, matchFlags, xpathSyntax);
    }

    private IndexedKey keyOfContent(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs,
            int matchFlags, boolean xpathSyntax) throws XPathException {
        BytesRef key = null;
        if (Type.subTypeOf(content.getType(), Type.STRING)) {
            if (operator != RangeIndex.Operator.MATCH) {
                key = analyzeContent(field, qname, content.getStringValue(), docs);
            }
            if (LOG.isDebugEnabled()) {
                LOG.debug("QUERY field={} qname={} input={} key={} operator={}",
                        field, qname, content.getStringValue(), safeBytesRefToDisplay(key), operator);
            }
            final IndexedKey stringKey = stringKey(field, content, key, operator, matchFlags, xpathSyntax);
            if (stringKey != null) {
                return stringKey;
            }
        }
        return pointOrTermKey(content, key);
    }

    /**
     * The key of a string for the operators that ask for terms.
     *
     * @return the key, or null for the comparisons of order, which a range of terms answers
     */
    private static @Nullable IndexedKey stringKey(final String field, final AtomicValue content, final BytesRef key,
            final RangeIndex.Operator operator, final int matchFlags, final boolean xpathSyntax) throws XPathException {
        return switch (operator) {
            case EQ, NE -> new IndexedKey.TermKey(key);
            case STARTS_WITH, ENDS_WITH, CONTAINS ->
                    new IndexedKey.Pattern(partQuery(field, key, operator), new LongTexts.Compared(operator, key));
            case MATCH -> {
                final AutomatonQuery pattern = matchQuery(field, content.getStringValue(), matchFlags, xpathSyntax);
                yield new IndexedKey.Pattern(pattern, new LongTexts.Matched(pattern));
            }
            default -> null;
        };
    }

    /** The nodes whose term starts with the key, ends with it or holds it. No term holds a key longer than any term. */
    private static Query partQuery(final String field, final BytesRef key, final RangeIndex.Operator operator) {
        if (LongTexts.isLong(key)) {
            return new MatchNoDocsQuery();
        }
        return operator == RangeIndex.Operator.STARTS_WITH
                ? new PrefixQuery(new Term(field, key))
                : wildcardAround(field, key, operator == RangeIndex.Operator.CONTAINS);
    }

    /** The nodes whose term ends with the key, or holds it when {@code both} is set. */
    private static Query wildcardAround(final String field, final BytesRef key, final boolean both) {
        final BytesRefBuilder bytes = new BytesRefBuilder();
        bytes.append((byte) '*');
        bytes.append(escapeWildcards(key));
        if (both) {
            bytes.append((byte) '*');
        }
        return new WildcardQuery(new Term(field, bytes.toBytesRef()));
    }

    private static AutomatonQuery matchQuery(final String field, final String pattern, final int matchFlags,
            final boolean xpathSyntax) throws XPathException {
        try {
            // for fn:matches, Lookup checks isServable first and falls back to fn:matches, so this is
            // the last line of defense rather than the expected path
            return xpathSyntax
                    ? XPathToLuceneRegexTranslator.toQuery(field, pattern, matchFlags)
                    : XPathToLuceneRegexTranslator.toLuceneSyntaxQuery(field, pattern, matchFlags);
        } catch (final IllegalArgumentException | TooComplexToDeterminizeException e) {
            throw new XPathException(ErrorCodes.FORX0002,
                    "Invalid regular expression '" + pattern + "': " + e.getMessage());
        }
    }

    /**
     * The key of a value that is not a string, and of a comparison of order on a string.
     *
     * @param key the analyzed key of a string, null for any other key
     */
    private static IndexedKey pointOrTermKey(final AtomicValue content, final @Nullable BytesRef key)
            throws XPathException {
        return KeyDomain.of(content.getType()).key(content, key);
    }

    /**
     * The key as a literal inside the term of a {@link WildcardQuery}: the characters that Lucene reads as wildcard
     * syntax have no such meaning in the key of a comparison, so they are escaped.
     *
     * @param key the key
     * @return the key with the wildcard characters and the escape character escaped
     */
    private static BytesRef escapeWildcards(final BytesRef key) {
        final BytesRefBuilder escaped = new BytesRefBuilder();
        for (int i = key.offset; i < key.offset + key.length; i++) {
            final byte b = key.bytes[i];
            if (b == WildcardQuery.WILDCARD_STRING || b == WildcardQuery.WILDCARD_CHAR || b == WildcardQuery.WILDCARD_ESCAPE) {
                escaped.append((byte) WildcardQuery.WILDCARD_ESCAPE);
            }
            escaped.append(b);
        }
        return escaped.get();
    }

    @Override
    public String getIndexId() {
        return index.getIndexId();
    }

    @Override
    public String getIndexName() {
        return index.getIndexName();
    }

    @Override
    public Object configure(IndexController controller, NodeList configNodes, Map<String, String> namespaces) throws DatabaseConfigurationException {
        LOG.debug("Configuring lucene index...");
        return new RangeIndexConfig(configNodes, namespaces);
    }

    @Override
    public void setDocument(DocumentImpl document) {
        setDocument(document, ReindexMode.UNKNOWN);
    }

    @Override
    public void setDocument(DocumentImpl document, ReindexMode mode) {
        this.currentDoc = document;
        IndexSpec indexConf = document.getCollection().getIndexConfiguration(broker);
        if (indexConf != null) {
            config = (RangeIndexConfig) indexConf.getCustomIndexSpec(RangeIndex.ID);
            if (config != null)
                // Create a copy of the original RangeIndexConfig (there's only one per db instance),
                // so we can safely work with it.
                config = new RangeIndexConfig(config);
        } else {
            config = RangeIndexConfig.DEFAULT_CONFIG;
        }
        this.mode = mode;
    }

    @Override
    public void setMode(ReindexMode mode) {
        this.mode = mode;
        switch (mode) {
            case STORE -> {
                if (nodesToWrite == null) {
                    nodesToWrite = new ArrayList<>();
                } else {
                    nodesToWrite.clear();
                }
                cachedNodesSize = 0;
            }
            case REMOVE_SOME_NODES -> {
                nodesToRemove = new TreeSet<>();
            }
            default -> {
            }
        }
    }

    @Override
    public DocumentImpl getDocument() {
        return currentDoc;
    }

    @Override
    public ReindexMode getMode() {
        return mode;
    }

    @Override
    public <T extends IStoredNode> IStoredNode getReindexRoot(IStoredNode<T> node, NodePath path, boolean insert, boolean includeSelf) {
//        if (node.getNodeType() == Node.ATTRIBUTE_NODE)
//            return null;
        if (config == null)
            return null;
        NodePath2 p = new NodePath2((NodePath2)path);
        boolean reindexRequired = false;
        if (node.getNodeType() == Node.ELEMENT_NODE && !includeSelf) {
            p.removeLastNode();
        }
        while (p.length() > 0) {
            if (config.matches(p)) {
                reindexRequired = true;
                break;
            }
            p.removeLastNode();
        }
        if (reindexRequired) {
            p = new NodePath2((NodePath2)path);
            IStoredNode topMost = null;
            IStoredNode currentNode = node;
            if (currentNode.getNodeType() != Node.ELEMENT_NODE)
                currentNode = currentNode.getParentStoredNode();
            while (currentNode != null) {
                if (config.matches(p))
                    topMost = currentNode;
                currentNode = currentNode.getParentStoredNode();
                p.removeLastNode();
            }
            return topMost;
        }
        return null;
    }

    @Override
    public QueryRewriter getQueryRewriter(XQueryContext context) {
        return new RangeQueryRewriter(context);
    }

    @Override
    public StreamListener getListener() {
        return listener;
    }

    @Override
    public MatchListener getMatchListener(DBBroker broker, NodeProxy proxy) {
        // range index does not support matches
        return null;
    }

    @Override
    public void flush() {
        switch (mode) {
            case STORE -> {
                write();
            }
            case REMOVE_SOME_NODES -> {
                removeNodes();
            }
            case REMOVE_ALL_NODES -> {
                removeDocument(currentDoc.getDocId());
            }
            default -> {
            }
        }
    }

    @Override
    public void removeCollection(Collection collection, DBBroker broker, boolean reindex) throws PermissionDeniedException {
        if (LOG.isDebugEnabled())
            LOG.debug("Removing collection {}", collection.getURI());
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            for (Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                DocumentImpl doc = i.next();
                writer.deleteDocuments(IntField.newExactQuery(FIELD_DOC_ID, doc.getDocId()));
            }
        } catch (IOException | PermissionDeniedException | LockException e) {
            LOG.error("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            if (reindex) {
                try {
                    index.sync();
                } catch (DBException e) {
                    LOG.warn("Exception during reindex: {}", e.getMessage(), e);
                }
            }
            mode = ReindexMode.STORE;
        }
        if (LOG.isDebugEnabled())
            LOG.debug("Collection removed.");
    }

    protected void removeDocument(int docId) {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            writer.deleteDocuments(IntField.newExactQuery(FIELD_DOC_ID, docId));
        } catch (IOException e) {
            LOG.warn("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            mode = ReindexMode.STORE;
        }
    }

    /**
     * Remove specific nodes from the index. This method is used for node updates
     * and called from flush() if the worker is in {@link ReindexMode#REMOVE_SOME_NODES}
     * mode.
     */
    protected void removeNodes() {
        if (nodesToRemove == null)
            return;
        IndexWriter writer = null;
        try {
            writer = index.getWriter();

            for (NodeId nodeId : nodesToRemove) {
                Term it = new Term(FIELD_ID, new BytesRef(LuceneUtil.createId(currentDoc.getDocId(), nodeId)));
                TermQuery iq = new TermQuery(it);
                writer.deleteDocuments(iq);
            }
        } catch (IOException e) {
            LOG.warn("Error while deleting lucene index entries: {}", e.getMessage(), e);
        } finally {
            nodesToRemove = null;
            index.releaseWriter(writer);
        }
    }

    @Override
    public boolean checkIndex(DBBroker broker) {
        return false;  //To change body of implemented methods use File | Settings | File Templates.
    }

    protected void indexText(NodeHandle nodeHandle, QName qname, NodePath path, RangeIndexConfigElement config, TextCollector collector) {
        RangeIndexDoc pending = new RangeIndexDoc(nodeHandle.getNodeId(), qname, path, collector, config);
        pending.setAddress(nodeHandle.getInternalAddress());
        nodesToWrite.add(pending);
        cachedNodesSize += collector.length();
        if (cachedNodesSize > maxCachedNodesSize)
            write();
    }

    private void write() {
        if (nodesToWrite == null || nodesToWrite.isEmpty())
            return;
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            for (final RangeIndexDoc pending : nodesToWrite) {
                final Map<String, Analyzer> documentAnalyzers = new HashMap<>();
                final Document doc = luceneDocument(pending, documentAnalyzers);
                index.addDocument(writer, doc, documentAnalyzers);
            }
        } catch (IOException e) {
            LOG.warn("An exception was caught while indexing document: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            nodesToWrite = new ArrayList<>();
            cachedNodesSize = 0;
        }
    }

    /**
     * The Lucene document of a node: its ids, and a field for each text collected of it.
     *
     * @param analyzers receives the analyzer of each field that has one of its own
     */
    private Document luceneDocument(final RangeIndexDoc pending, final Map<String, Analyzer> analyzers)
            throws IOException {
        final Document doc = new Document();
        final byte[] nodeId = LuceneUtil.encodeNodeIdWithUnits(pending.getNodeId());
        doc.add(new BinaryDocValuesField(FIELD_NODE_ID, new BytesRef(nodeId)));
        if (pending.getCollector().hasFields() && pending.getAddress() != -1) {
            final byte[] address = ByteConversion.longToByte(pending.getAddress());
            doc.add(new BinaryDocValuesField(FIELD_ADDRESS, new BytesRef(address)));
        }

        // the id by which the entries of the node are removed
        final byte[] id = LuceneUtil.createId(currentDoc.getDocId(), pending.getNodeId());
        doc.add(new Field(FIELD_ID, new BinaryTokenStream(new BytesRef(id)), LuceneUtil.TYPE_NODE_ID));

        for (final TextCollector.Field field : pending.getCollector().getFields()) {
            addText(doc, pending, field, analyzers);
        }

        // the document id: indexed for queries, as a doc value and stored for retrieval
        doc.add(new IntField(FIELD_DOC_ID, currentDoc.getDocId(), Field.Store.NO));
        doc.add(new SortedNumericDocValuesField(FIELD_DOC_ID, currentDoc.getDocId()));
        doc.add(new StoredField(FIELD_DOC_ID, currentDoc.getDocId()));
        return doc;
    }

    /** Adds the field for one collected text, or nothing if the text is no value of the type that the index has. */
    private void addText(final Document doc, final RangeIndexDoc pending, final TextCollector.Field collected,
            final Map<String, Analyzer> analyzers) throws IOException {
        final String name = collected.isNamed()
                ? collected.getName()
                : LuceneFieldNames.encodeQName(pending.getQName(), index.getBrokerPool().getSymbols());
        addRawText(doc, pending.getConfig(), collected, name);
        final String text = pending.getConfig().indexedText(name, collected);
        final Field field = pending.getConfig().convertToField(name, text);
        if (field == null) {
            return;
        }
        // Register field analyzer so TextField tokenization at index time matches query-time analyzeContent.
        final Analyzer analyzer = pending.getConfig().getAnalyzer(name);
        if (analyzer != null) {
            index.addFieldAnalyzer(name, analyzer);
            analyzers.put(name, analyzer);
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("INDEX field={} content={} analyzer={}",
                    name, text, analyzer != null ? analyzer.getClass().getSimpleName() : "null");
        }
        for (final Field indexed : analyzer == null ? List.of(field) : LongTexts.fields(name, field, analyzer)) {
            doc.add(indexed);
        }
    }

    /**
     * Adds the text as written of a typed field, which a comparison with a string key compares
     * ({@link RangeIndexConfigElement#keepsRawText}); also a text the type cannot read.
     */
    private static void addRawText(final Document doc, final RangeIndexConfigElement config, final TextCollector.Field field,
            final String contentField) throws IOException {
        if (config.keepsRawText(field.isNamed() ? contentField : null)) {
            final String rawField = LuceneFieldNames.rawTextField(contentField);
            final Field text = new StringField(rawField, field.getRawContent(), Field.Store.NO);
            for (final Field indexed : LongTexts.fields(rawField, text, null)) {
                doc.add(indexed);
            }
        }
    }

    public NodeSet query(int contextId, DocumentSet docs, NodeSet contextSet, List<QName> qnames, AtomicValue[] keys, RangeIndex.Operator operator, int axis) throws IOException, XPathException {
        return query(contextId, docs, contextSet, qnames, keys, operator, axis, 0, false);
    }

    /**
     * @param xpathSyntax see {@link #toQuery(String, QName, AtomicValue, RangeIndex.Operator, DocumentSet, int, boolean)}
     */
    public NodeSet query(int contextId, DocumentSet docs, NodeSet contextSet, List<QName> qnames, AtomicValue[] keys, RangeIndex.Operator operator, int axis,
            int matchFlags, boolean xpathSyntax) throws IOException, XPathException {
        return queryNames(contextId, docs, contextSet, qnames, axis, (field, qname) -> keys.length > 1
                ? keysQueries(field, qname, keys, operator, docs, matchFlags, xpathSyntax)
                : List.of(toQuery(field, qname, keys[0], operator, docs, matchFlags, xpathSyntax)));
    }

    /**
     * The nodes whose text as written compares with a string key as the operator says: the comparison of a string key
     * with the text of a typed index, which keeps that text beside the typed value
     * ({@link RangeIndexConfigElement#keepsRawText}). The keys are compared as they are, by codepoint, with no conversion
     * to the index's type, no case or whitespace treatment and no analyzer: as the comparison compares the string value
     * of the node.
     *
     * @param contextId the id of the expression that asks
     * @param docs the documents to search
     * @param contextSet the context nodes, or null
     * @param qnames the names of the compared nodes
     * @param keys the keys, each compared by its string value
     * @param operator the operator; not {@link RangeIndex.Operator#MATCH}, which is no comparison
     * @param axis the axis from the context to the compared nodes
     * @return the nodes found
     * @throws IOException if the index cannot be read
     * @throws XPathException if a query cannot be built
     */
    public NodeSet queryRawText(final int contextId, final DocumentSet docs, final NodeSet contextSet, final List<QName> qnames,
            final AtomicValue[] keys, final RangeIndex.Operator operator, final int axis) throws IOException, XPathException {
        return queryNames(contextId, docs, contextSet, qnames, axis, (field, qname) -> {
            final String rawField = LuceneFieldNames.rawTextField(field);
            final List<IndexedKey> rawKeys = new ArrayList<>(keys.length);
            for (final AtomicValue key : keys) {
                rawKeys.add(rawTextKey(rawField, key, operator));
            }
            return LongTexts.queries(rawField, rawKeys, operator, IndexSearcher.getMaxClauseCount());
        });
    }

    /** How the queries of the keys on the field of one name are built: one, or several whose nodes together are the answer. */
    @FunctionalInterface
    private interface KeyQueries {
        List<Query> build(String field, QName qname) throws XPathException;
    }

    private NodeSet queryNames(final int contextId, final DocumentSet docs, final NodeSet contextSet, final List<QName> qnames,
            final int axis, final KeyQueries keyQueries) throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            final NodeSet resultSet = new NewArrayNodeSet();
            for (final QName qname : getDefinedIndexes(qnames)) {
                final String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                final short nodeType = qname.getNameType() == ElementValue.ATTRIBUTE ? Node.ATTRIBUTE_NODE : Node.ELEMENT_NODE;
                for (final Query query : keyQueries.build(field, qname)) {
                    resultSet.addAll(doQuery(contextId, docs, contextSet, axis, searcher.searcher(), nodeType, query));
                }
            }
            return resultSet;
        });
    }

    /**
     * The key of a string on the raw text of a typed index: the string branch, with the key as it is.
     *
     * @param rawField the field of the raw text
     * @param key the key, compared by its string value
     * @param operator the operator
     * @return the key
     * @throws XPathException if the query of a pattern cannot be built
     */
    private static IndexedKey rawTextKey(final String rawField, final AtomicValue key, final RangeIndex.Operator operator)
            throws XPathException {
        final StringValue text = new StringValue(key.getStringValue());
        final BytesRef bytes = new BytesRef(text.getStringValue());
        final IndexedKey stringKey = stringKey(rawField, text, bytes, operator, 0, true);
        return stringKey != null ? stringKey : pointOrTermKey(text, bytes);
    }

    private static AtomicValue[] atomized(final Sequence keys) throws XPathException {
        final AtomicValue[] values = new AtomicValue[keys.getItemCount()];
        int i = 0;
        for (final SequenceIterator ki = keys.iterate(); ki.hasNext(); i++) {
            values[i] = ki.nextItem().atomize();
        }
        return values;
    }

    public NodeSet queryField(int contextId, DocumentSet docs, NodeSet contextSet, Sequence fields, Sequence[] keys, RangeIndex.Operator[] operators, int axis) throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            // a node has to match every field; the keys of one field may be asked for in parts, each part with the
            // conditions of the other fields, and the nodes of all parts together are the answer
            final int fieldCount = fields.getItemCount();
            List<List<Query>> conjunctions = List.of(List.of());
            int j = 0;
            for (SequenceIterator i = fields.iterate(); i.hasNext(); j++) {
                final String field = i.nextItem().getStringValue();
                final List<Query> parts = keys[j].getItemCount() > 1
                        ? fieldKeysQueries(field, atomized(keys[j]), operators[j], docs, fieldCount)
                        : List.of(toQuery(field, null, keys[j].itemAt(0).atomize(), operators[j], docs));
                conjunctions = withEachPart(conjunctions, parts);
            }
            final NodeSet resultSet = new NewArrayNodeSet();
            for (final List<Query> conjunction : conjunctions) {
                resultSet.addAll(doQuery(contextId, docs, contextSet, axis, searcher.searcher(), Node.ELEMENT_NODE, all(conjunction)));
            }
            return resultSet;
        });
    }

    /** The keys of one of several fields, each part within an equal share of Lucene's limit of clauses. */
    private List<Query> fieldKeysQueries(final String field, final AtomicValue[] keys, final RangeIndex.Operator operator,
            final DocumentSet docs, final int fieldCount) throws XPathException {
        final List<IndexedKey> indexedKeys = new ArrayList<>(keys.length);
        for (final AtomicValue key : keys) {
            indexedKeys.add(indexedKey(field, null, key, operator, docs, 0, false));
        }
        final int limit = Math.max(1, IndexSearcher.getMaxClauseCount() / fieldCount);
        return LongTexts.queries(field, indexedKeys, operator, limit);
    }

    private static List<List<Query>> withEachPart(final List<List<Query>> conjunctions, final List<Query> parts) {
        final List<List<Query>> result = new ArrayList<>(conjunctions.size() * parts.size());
        for (final List<Query> conjunction : conjunctions) {
            for (final Query part : parts) {
                final List<Query> extended = new ArrayList<>(conjunction);
                extended.add(part);
                result.add(extended);
            }
        }
        return result;
    }

    private static Query all(final List<Query> queries) {
        if (queries.size() == 1) {
            return queries.getFirst();
        }
        final BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (final Query query : queries) {
            builder.add(query, BooleanClause.Occur.MUST);
        }
        return builder.build();
    }

//    private OpenBitSet getDocs(DocumentSet docs, IndexSearcher searcher) throws IOException {
//        OpenBitSet bits = new OpenBitSet(searcher.getIndexReader().maxDoc());
//        for (Iterator i = docs.getDocumentIterator(); i.hasNext(); ) {
//            DocumentImpl nextDoc = (DocumentImpl) i.next();
//            Term dt = new Term(FIELD_DOC_ID, NumericUtils.intToPrefixCoded(nextDoc.getDocId()));
//            TermDocs td = searcher.getIndexReader().termDocs(dt);
//            while (td.next()) {
//                bits.set(td.doc());
//            }
//            td.close();
//        }
//        return bits;
//    }

    private NodeSet doQuery(final int contextId, final DocumentSet docs, final NodeSet contextSet, final int axis,
                            IndexSearcher searcher, final short nodeType, Query query) throws IOException {
        SearchCollector collector = new SearchCollector(docs, contextSet, nodeType, axis, contextId);
        searcher.search(query, collector);
        return collector.getResultSet();
    }

    private class SearchCollector implements Collector {
        private final NodeSet resultSet;
        private final NodeSet contextSet;
        private final short nodeType;
        private final int axis;
        private final int contextId;
        private final DocumentSet docs;
        /** The documents of a context that holds only document nodes, see {@link #onlyDocumentNodes}; otherwise null. */
        private final @Nullable DocumentSet contextDocuments;

        public SearchCollector(DocumentSet docs, NodeSet contextSet, short nodeType, int axis, int contextId) {
            this.resultSet = new NewArrayNodeSet();
            this.docs = docs;
            this.contextSet = contextSet;
            this.nodeType = nodeType;
            this.axis = axis;
            this.contextId = contextId;
            this.contextDocuments = axis == NodeSet.DESCENDANT && onlyDocumentNodes(contextSet) ? contextSet.getDocumentSet() : null;
        }

        /**
         * Whether every node of the context is a document node, so that a hit is below the context exactly when its document
         * is in the context. A virtual set is not realized to find out.
         */
        private static boolean onlyDocumentNodes(@Nullable final NodeSet contextSet) {
            if (contextSet == null || contextSet instanceof VirtualNodeSet) {
                return false;
            }
            for (final NodeProxy node : contextSet) {
                if (node.getNodeId() != NodeId.DOCUMENT_NODE) {
                    return false;
                }
            }
            return true;
        }

        public NodeSet getResultSet() {
            return resultSet;
        }

        @Override
        public LeafCollector getLeafCollector(LeafReaderContext context) throws IOException {
            return new SearchLeafCollector(context);
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }

        private class SearchLeafCollector implements LeafCollector {
            private final LeafReader reader;
            private final SortedNumericDocValues sortedDocIdValues;
            private final NumericDocValues numericDocIdValues;
            private final BinaryDocValues nodeIdValues;
            private final BinaryDocValues addressValues;
            private int lastDocId = -1;
            private boolean lastDocumentInContext = false;

            public SearchLeafCollector(LeafReaderContext context) throws IOException {
                this.reader = context.reader();
                this.sortedDocIdValues = reader.getSortedNumericDocValues(FIELD_DOC_ID);
                this.numericDocIdValues = reader.getNumericDocValues(FIELD_DOC_ID);
                this.nodeIdValues = reader.getBinaryDocValues(FIELD_NODE_ID);
                this.addressValues = reader.getBinaryDocValues(FIELD_ADDRESS);
            }

            @Override
            public void setScorer(Scorable scorer) throws IOException {
                // ignore
            }

            @Override
            public void collect(int doc) throws IOException {
                int docId;
                if (sortedDocIdValues != null && sortedDocIdValues.advanceExact(doc)) {
                    docId = (int) sortedDocIdValues.nextValue();
                } else if (numericDocIdValues != null && numericDocIdValues.advanceExact(doc)) {
                    docId = (int) numericDocIdValues.longValue();
                } else {
                    docId = reader.storedFields().document(doc).getField(FIELD_DOC_ID).numericValue().intValue();
                }
                DocumentImpl storedDocument = docs.getDoc(docId);
                if (storedDocument == null) {
                    return;
                }

                if (nodeIdValues == null || !nodeIdValues.advanceExact(doc)) {
                    return;
                }
                final BytesRef ref = nodeIdValues.binaryValue();

                final int units = ByteConversion.byteToShortH(ref.bytes, ref.offset);
                final NodeId nodeId = index.getBrokerPool().getNodeFactory().createFromData(units, ref.bytes, ref.offset + 2);

                // if a context set is specified, we can directly check if the
                // matching node is a descendant of one of the nodes
                // in the context set.
                if (contextSet != null) {
                    addBelowContext(doc, storedDocument, nodeId);
                } else {
                    NodeProxy storedNode = new NodeProxy(null, storedDocument, nodeId);
                    storedNode.setNodeType(nodeType);
                    getAddress(doc, storedNode);
                    resultSet.add(storedNode);
                }
            }

            /**
             * Adds a hit if it is below the context. For the descendant axis the test is made once per document when the
             * document node is in the context (all its nodes are below it), and per hit otherwise: the walk up to a context
             * node is the cost of a hit, and a context that is part of the documents is where it saves the most.
             */
            private void addBelowContext(final int doc, final DocumentImpl storedDocument, final NodeId nodeId) throws IOException {
                int sizeHint = contextSet.getSizeHint(storedDocument);
                if (axis == NodeSet.DESCENDANT && documentInContext(storedDocument)) {
                    final NodeProxy storedNode = new NodeProxy(null, storedDocument, nodeId);
                    storedNode.setNodeType(nodeType);
                    getAddress(doc, storedNode);
                    resultSet.add(storedNode, sizeHint);
                    return;
                }
                // for SELF, a match below a context node is not that node's
                NodeProxy parentNode = (axis == SELF) ? contextSet.get(storedDocument, nodeId)
                        : contextSet.parentWithChild(storedDocument, nodeId, false, true);
                if (parentNode != null) {
                    NodeProxy storedNode = new NodeProxy(parentNode.getExpression(), storedDocument, nodeId);
                    storedNode.setNodeType(nodeType);
                    getAddress(doc, storedNode);
                    if (axis == NodeSet.ANCESTOR || axis == SELF) {
                        resultSet.add(parentNode, sizeHint);
                        NodeProxy.propagatePredicateContextFrom(parentNode, storedNode, contextId);
                    } else {
                        resultSet.add(storedNode, sizeHint);
                    }
                }
            }

            /** Whether the document node of a hit's document is in the context, decided once per document. */
            private boolean documentInContext(final DocumentImpl document) {
                if (document.getDocId() != lastDocId) {
                    lastDocId = document.getDocId();
                    lastDocumentInContext = contextDocuments != null
                            ? contextDocuments.contains(lastDocId)
                            : contextSet.get(document, NodeId.DOCUMENT_NODE) != null;
                }
                return lastDocumentInContext;
            }

            private void getAddress(int doc, NodeHandle storedNode) throws IOException {
                if (addressValues != null && addressValues.advanceExact(doc)) {
                    final BytesRef ref = addressValues.binaryValue();
                    if (ref.offset < ref.bytes.length) {
                        final long address = ByteConversion.byteToLong(ref.bytes, ref.offset);
                        storedNode.setInternalAddress(address);
                    }
                }
            }
        }
    }

    /**
     * Check index configurations for all collection in the given DocumentSet and return
     * a list of QNames, which have indexes defined on them.
     *
     * @return List of QName objects on which indexes are defined
     */
    private List<QName> getDefinedIndexes(List<QName> qnames) throws IOException {
        List<QName> indexes = new ArrayList<>(20);
        if (qnames != null && !qnames.isEmpty()) {
            for (QName qname : qnames) {
                if (qname.getLocalPart() == null || qname.getNamespaceURI() == null)
                    getDefinedIndexesFor(qname, indexes);
                else
                    indexes.add(qname);
            }
            return indexes;
        }
        return getDefinedIndexesFor(null, indexes);
    }

    private List<QName> getDefinedIndexesFor(QName qname, final List<QName> indexes) throws IOException {
        return index.withReader(reader -> {
            for (LeafReaderContext context : reader.leaves()) {
                for (FieldInfo info : context.reader().getFieldInfos()) {
                    QName name = LuceneFieldNames.decodeQName(LuceneFieldNames.logicalName(info.name), index.getBrokerPool().getSymbols());
                    if (name != null && (qname == null || matchQName(qname, name)) && !indexes.contains(name)) {
                        indexes.add(name);
                    }
                }
            }
            return indexes;
        });
    }

    protected BytesRef analyzeContent(String field, QName qname, String data, DocumentSet docs) throws XPathException {
        final Analyzer analyzer = getAnalyzer(qname, field, docs);
        final String content = !isCaseSensitive(qname, field, docs) ? data.toLowerCase(Locale.ROOT) : data;
        if (LOG.isDebugEnabled()) {
            LOG.debug("ANALYZE field={} qname={} input={} analyzer={} caseSensitive={}",
                    field, qname, content, analyzer != null ? analyzer.getClass().getSimpleName() : "null", isCaseSensitive(qname, field, docs));
        }
        if (analyzer == null) {
            return new BytesRef(content);
        }
        try (TokenStream stream = analyzer.tokenStream(field, new StringReader(content))) {
            TermToBytesRefAttribute termAttr = stream.addAttribute(TermToBytesRefAttribute.class);
            BytesRef token = null;
            stream.reset();
            if (stream.incrementToken()) {
                token = BytesRef.deepCopyOf(termAttr.getBytesRef());
            }
            stream.end();
            if (LOG.isDebugEnabled()) {
                LOG.debug("ANALYZE result token={}", safeBytesRefToDisplay(token));
            }
            return token;
        } catch (IOException e) {
            throw new XPathException((Expression) null, "Error analyzing the query string: " + e.getMessage(), e);
        }
    }

    /**
     * Return the analyzer to be used for the given field or qname. Either field
     * or qname should be specified.
     */
    private Analyzer getAnalyzer(QName qname, String fieldName, DocumentSet docs) {
        for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            Collection collection = i.next();
            IndexSpec idxConf = collection.getIndexConfiguration(broker);
            if (idxConf != null) {
                RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null) {
                    Analyzer analyzer = config.getAnalyzer(qname, fieldName);
                    if (analyzer != null)
                        return analyzer;
                }
            }
        }
        return null;
    }

    /**
     * Return the analyzer to be used for the given field or qname. Either field
     * or qname should be specified.
     */
    private TypeConverter getTypeConverter(QName qname, String fieldName, DocumentSet docs) {
        for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            final IndexSpec idxConf = i.next().getIndexConfiguration(broker);
            if (idxConf != null) {
                final RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null) {
                    final TypeConverter converter = config.getTypeConverter(qname, fieldName);
                    if (converter != null) {
                        return converter;
                    }
                }
            }
        }
        return null;
    }

    private boolean isCaseSensitive(QName qname, String fieldName, DocumentSet docs) {
        for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            Collection collection = i.next();
            IndexSpec idxConf = collection.getIndexConfiguration(broker);
            if (idxConf != null) {
                RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null && !config.isCaseSensitive(qname, fieldName)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean matchQName(QName qname, QName candidate) {
        boolean match = true;
        if (qname.getLocalPart() != null)
            match = qname.getLocalPart().equals(candidate.getLocalPart());
        if (match && qname.getNamespaceURI() != null && !qname.getNamespaceURI().isEmpty())
            match = qname.getNamespaceURI().equals(candidate.getNamespaceURI());
        return match;
    }

    private class RangeIndexListener extends AbstractStreamListener {

        @Override
        public void startElement(Txn transaction, ElementImpl element, NodePath path) {
            if (mode == ReindexMode.STORE && config != null) {
                if (contentStack != null) {
                    for (final TextCollector extractor : contentStack) {
                        extractor.startElement(element.getQName(), path);
                    }
                }
                Iterator<RangeIndexConfigElement> configIter = config.getConfig(path);
                if (configIter != null) {
                    if (contentStack == null) {
                        contentStack = new ArrayDeque<>();
                    }
                    while (configIter.hasNext()) {
                        RangeIndexConfigElement configuration = configIter.next();
                        if (configuration.match(path)) {
                            TextCollector collector = configuration.getCollector(path);
                            collector.startElement(element.getQName(), path);
                            contentStack.push(collector);
                        }
                    }
                }
            }
            super.startElement(transaction, element, path);
        }

        @Override
        public void attribute(Txn transaction, AttrImpl attrib, NodePath path) {
            path.addComponent(attrib.getQName());
            if (contentStack != null) {
                for (final TextCollector collector : contentStack) {
                    collector.attribute(attrib, path);
                }
            }
            Iterator<RangeIndexConfigElement> configIter = null;
            if (config != null)
                configIter = config.getConfig(path);
            if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                if (mode == ReindexMode.REMOVE_SOME_NODES) {
                    nodesToRemove.add(attrib.getNodeId());
                } else {
                    while (configIter.hasNext()) {
                        RangeIndexConfigElement configuration = configIter.next();
                        if (configuration.match(path)) {
                            // null fieldName: simple attribute index has no fields
                            SimpleTextCollector collector = new SimpleTextCollector(
                                attrib.getValue(),
                                configuration.getWsTreatment(),
                                configuration.isCaseSensitive(null));
                            indexText(attrib, attrib.getQName(), path, configuration, collector);
                        }
                    }
                }
            }
            path.removeLastComponent();
            super.attribute(transaction, attrib, path);
        }

        @Override
        public void endElement(Txn transaction, ElementImpl element, NodePath path) {
            if (config != null) {
                if (mode == ReindexMode.STORE && contentStack != null) {
                    for (final TextCollector extractor : contentStack) {
                        extractor.endElement(element.getQName(), path);
                    }
                }
                Iterator<RangeIndexConfigElement> configIter = config.getConfig(path);
                if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                    if (mode == ReindexMode.REMOVE_SOME_NODES) {
                        nodesToRemove.add(element.getNodeId());
                    } else if (configIter.hasNext()) {
                        // startElement pushed one collector per matching definition, in configuration order.
                        final Deque<RangeIndexConfigElement> matching = new ArrayDeque<>();
                        while (configIter.hasNext()) {
                            final RangeIndexConfigElement configuration = configIter.next();
                            if (configuration.match(path)) {
                                matching.push(configuration);
                            }
                        }
                        for (final RangeIndexConfigElement configuration : matching) {
                            final TextCollector collector = contentStack.pop();
                            if (!(collector instanceof final ComplexTextCollector ctc)
                                    || ctc.getConfig().matchConditions(element)) {
                                indexText(element, element.getQName(), path, configuration, collector);
                            }
                        }
                    }
                }
            }
            super.endElement(transaction, element, path);
        }

        @Override
        public void characters(Txn transaction, AbstractCharacterData text, NodePath path) {
            if (contentStack != null) {
                for (final TextCollector collector : contentStack) {
                    collector.characters(text, path);
                }
            }
            super.characters(transaction, text, path);
        }

        @Override
        public IndexWorker getWorker() {
            return RangeIndexWorker.this;
        }
    }

    /**
     * Optimize the Lucene index by merging all segments into a single one. This
     * may take a while and write operations will be blocked during the optimize.
     *
     * @see org.apache.lucene.index.IndexWriter#forceMerge(int)
     */
    public void optimize() {
        IndexWriter writer = null;
        try {
            writer = index.getWriter(true);
            writer.forceMerge(1, true);
            writer.commit();
        } catch (IOException e) {
            LOG.warn("An exception was caught while optimizing the lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
        }
    }

//    public static class DocIdSelector implements FieldSelector {
//
//        private static final long serialVersionUID = -4899170629980829109L;
//
//        public FieldSelectorResult accept(String fieldName) {
//            if (FIELD_DOC_ID.equals(fieldName)) {
//                return FieldSelectorResult.LOAD;
//            } else if (FIELD_NODE_ID.equals(fieldName)) {
//                return FieldSelectorResult.LATENT;
//            }
//            return FieldSelectorResult.NO_LOAD;
//        }
//    }

    @Override
    public Occurrences[] scanIndex(XQueryContext context, DocumentSet docs, NodeSet nodes, Map hints) {
        try {
            List<QName> qnames = hints == null ? null : (List<QName>)hints.get(QNAMES_KEY);
            qnames = getDefinedIndexes(qnames);
            // Hints (if present) may restrict the scan by start/end value and maximum number of terms.
            String start = null;
            String end = null;
            long max = Long.MAX_VALUE;
            if (hints != null) {
                Object vstart = hints.get(START_VALUE);
                Object vend = hints.get(END_VALUE);
                start = vstart == null ? null : vstart.toString();
                end = vend == null ? null : vend.toString();
                IntegerValue vmax = (IntegerValue) hints.get(VALUE_COUNT);
                max = vmax == null ? Long.MAX_VALUE : vmax.getValue();
            }
            return scanIndexByQName(qnames, docs, nodes, start, end, max);
        } catch (IOException e) {
            LOG.warn("Failed to scan index: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    public Occurrences[] scanIndexByField(String field, DocumentSet docs, String start, long max) {
        try {
            return index.withReader(reader -> {
                // range:index-keys-for-field passes a negative maximum for none
                final long limit = max < 0 ? Long.MAX_VALUE : max;
                TreeMap<String, Occurrences> map = new TreeMap<>();
                scan(docs, null, start, null, limit, map, reader, field);
                scanLongTexts(docs, null, start, null, limit, map, reader, field);
                final List<Occurrences> occur = new ArrayList<>(map.values());

                // a numeric field has no terms, and a field of text has no numeric keys
                final KeyDomain domain = getDomain(config -> config.getDomain(field), docs);
                if (domain != null && domain.listsDocValues()) {
                    final TreeMap<Comparable, Occurrences> numericKeys = new TreeMap<>(NumericKeys.ORDER);
                    scanNumericKeys(reader, field, domain, docs, null, start, limit, numericKeys);
                    occur.addAll(numericKeys.values());
                }
                return occur.toArray(new Occurrences[0]);
            });
        } catch (IOException e) {
            LOG.warn("Failed to scan index: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    private Occurrences[] scanIndexByQName(List<QName> qnames, DocumentSet docs, NodeSet nodes, String start, String end, long max) throws IOException {
        return index.withReader(reader -> {
            TreeMap<String, Occurrences> map = new TreeMap<>();
            final TreeMap<Comparable, Occurrences> numericKeys = new TreeMap<>(NumericKeys.ORDER);
            for (QName qname : qnames) {
                String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                final KeyDomain domain = getDomain(config -> config.getDomain(qname), docs);
                if (domain != null && domain.listsDocValues()) {
                    scanNumericKeys(reader, field, domain, docs, nodes, start, max, numericKeys);
                } else {
                    scan(docs, nodes, start, end, max, map, reader, field);
                    scanLongTexts(docs, nodes, start, end, max, map, reader, field);
                }
            }
            final List<Occurrences> occur = new ArrayList<>(map.values());
            occur.addAll(numericKeys.values());
            return occur.toArray(new Occurrences[0]);
        });
    }

    /**
     * Lists the keys of an index of numbers or dates, which has no terms to walk. A start value
     * that is not of the index type lists nothing. A negative maximum is no maximum.
     */
    private void scanNumericKeys(final IndexReader reader, final String field, final KeyDomain domain, final DocumentSet docs,
            final NodeSet nodes, final String start, final long max, final TreeMap<Comparable, Occurrences> keys) throws IOException {
        try {
            NumericKeys.scan(index.getBrokerPool(), reader, field, domain, docs, nodes, domain.lowerBound(start), keys);
        } catch (final XPathException e) {
            return;
        }
        while (max >= 0 && keys.size() > max) {
            keys.pollLastEntry();
        }
    }

    /**
     * The domain of the index that the collections of the documents define for a name or a field, or null.
     */
    private @Nullable KeyDomain getDomain(final Function<RangeIndexConfig, KeyDomain> domainOf, final DocumentSet docs) {
        for (final Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            final IndexSpec idxConf = i.next().getIndexConfiguration(broker);
            if (idxConf != null) {
                final RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                final KeyDomain domain = config == null ? null : domainOf.apply(config);
                if (domain != null) {
                    return domain;
                }
            }
        }
        return null;
    }

    private void scan(final DocumentSet docs, final NodeSet nodes, final String start, final String end, final long max,
            final TreeMap<String, Occurrences> map, final IndexReader reader, final String field) throws IOException {
        for (final LeafReaderContext context : reader.leaves()) {
            final Terms terms = context.reader().terms(field);
            if (terms != null) {
                final NodeReader nodeReader = new NodeReader(index.getBrokerPool(), context.reader());
                scanTerms(docs, nodes, start, end, max, map, nodeReader, terms.iterator());
            }
        }
    }

    private static void scanTerms(final DocumentSet docs, final NodeSet nodes, final String start, final String end,
            final long max, final TreeMap<String, Occurrences> map, final NodeReader nodeReader, final TermsEnum terms)
            throws IOException {
        while (terms.next() != null) {
            final String term;
            try {
                term = terms.term().utf8ToString();
            } catch (final AssertionError e) {
                continue;
            }
            if (!isListed(term, start, end)) {
                continue;
            }
            /* Only skip when we've hit max and this would be a new term (#4805:
               must aggregate existing terms across all segments before limiting). */
            if (map.size() < max || map.containsKey(term)) {
                countNodes(docs, nodes, map, nodeReader, terms, term);
            } else if (!map.isEmpty() && term.compareTo(map.lastKey()) > 0) {
                /* No remaining term in this leaf can be in map; terms are sorted. */
                break;
            }
        }
    }

    /** Counts the listed nodes that have the current term. */
    private static void countNodes(final DocumentSet docs, final NodeSet nodes, final TreeMap<String, Occurrences> map,
            final NodeReader nodeReader, final TermsEnum terms, final String term) throws IOException {
        final PostingsEnum postings = terms.postings(null, PostingsEnum.NONE);
        while (postings.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            final DocumentImpl doc = nodeReader.documentOf(postings.docID(), docs, nodes);
            if (doc != null) {
                final Occurrences occurrences = map.computeIfAbsent(term, Occurrences::new);
                occurrences.addDocument(doc);
                occurrences.addOccurrences(postings.freq());
            }
        }
    }

    /**
     * Adds the texts that are too long for a term to a listing of terms, which then keeps its first keys up to the
     * maximum.
     */
    private void scanLongTexts(final DocumentSet docs, final NodeSet nodes, final String start, final String end,
            final long max, final TreeMap<String, Occurrences> map, final IndexReader reader, final String field)
            throws IOException {
        final String longTexts = LuceneFieldNames.longTextField(field);
        for (final LeafReaderContext context : reader.leaves()) {
            final LeafReader leafReader = context.reader();
            final PostingsEnum marked = LongTexts.marked(leafReader, longTexts);
            if (marked == null) {
                continue;
            }
            final NodeReader nodeReader = new NodeReader(index.getBrokerPool(), leafReader);
            while (marked.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                final DocumentImpl doc = nodeReader.documentOf(marked.docID(), docs, nodes);
                if (doc == null) {
                    continue;
                }
                for (final BytesRef text : LongTexts.read(leafReader.storedFields(), longTexts, marked.docID())) {
                    final String key = text.utf8ToString();
                    if (isListed(key, start, end)) {
                        final Occurrences occurrences = map.computeIfAbsent(key, Occurrences::new);
                        occurrences.addDocument(doc);
                        occurrences.addOccurrences(1);
                    }
                }
            }
        }
        while (map.size() > Math.max(0, max)) {
            map.pollLastEntry();
        }
    }

    /**
     * Whether a listing has the key: with an end value the keys up to it, otherwise those that start with the start
     * value.
     */
    private static boolean isListed(final String key, final @Nullable String start, final @Nullable String end) {
        if (end != null) {
            return key.compareTo(end) <= 0;
        }
        return start == null || key.startsWith(start);
    }
}
