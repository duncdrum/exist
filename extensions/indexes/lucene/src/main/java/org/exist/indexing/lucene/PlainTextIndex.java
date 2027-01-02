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
package org.exist.indexing.lucene;

import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.FloatDocValuesField;
import org.apache.lucene.document.IntField;
import org.apache.lucene.document.SortedNumericDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Collector;
import org.apache.lucene.search.FieldExistsQuery;
import org.apache.lucene.search.LeafCollector;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.Scorable;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.TopDocs;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.dom.memtree.NodeImpl;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.LockedDocument;
import org.exist.indexing.lucene.PlainTextHighlighter.Offset;
import org.exist.indexing.lucene.PlainTextIndexConfig.PlainTextField;
import org.exist.indexing.lucene.analyzers.IndexQueryAnalyzer;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.DBBroker;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.util.DatabaseConfigurationException;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.modules.lucene.QueryOptions;
import org.exist.xquery.value.NodeValue;
import org.jspecify.annotations.Nullable;
import org.xml.sax.helpers.AttributesImpl;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID_KEYWORD;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_URI;

/**
 * The text an application adds for a document with {@code ft:index}, for example the content of a PDF file: it is
 * written here, searched with {@code ft:search} and read with {@code ft:get-field}. Its entries belong to a document,
 * not to a node, and the text exists nowhere else. They are removed by {@link IndexEntries}.
 */
class PlainTextIndex {

    private static final Logger LOG = LuceneIndexWorker.LOG;

    private final LuceneIndex index;
    private final DBBroker broker;

    /** the entry that is open: further fields are added to it until it is written */
    private @Nullable Document pending = null;

    PlainTextIndex(final LuceneIndex index, final DBBroker broker) {
        this.index = index;
        this.broker = broker;
    }

    /**
     * Adds the fields of a {@code <doc>} to the open entry, or to a new one for the document if none is open.
     *
     * @param document the document the text belongs to
     * @param config the Lucene configuration of the document's collection, if there is one
     * @param descriptor the {@code <doc>} element
     * @throws DatabaseConfigurationException if the element cannot be read
     */
    void add(final DocumentImpl document, final @Nullable LuceneConfig config, final NodeValue descriptor)
            throws DatabaseConfigurationException {
        final String name = descriptor.getNode().getLocalName();
        if (!name.contentEquals("doc")) {
            LOG.error("Expected <doc> got <{}>", name);
            return;
        }
        final PlainTextIndexConfig doc = new PlainTextIndexConfig();
        doc.parse(descriptor);

        if (pending == null) {
            pending = newEntry(document);
        }
        for (final PlainTextField field : doc.getFields()) {
            pending.add(new TextField(field.getName(), field.getData().toString(), storeOf(field, config)));
        }
    }

    private static Document newEntry(final DocumentImpl document) {
        final int docId = document.getDocId();
        final Document entry = new Document();
        // IntField for queries, SortedNumericDocValuesField for collectors
        entry.add(new IntField(FIELD_DOC_ID, docId, Field.Store.NO));
        entry.add(new StringField(FIELD_DOC_ID_KEYWORD, Integer.toString(docId), Field.Store.NO));
        entry.add(new SortedNumericDocValuesField(FIELD_DOC_ID, docId));
        entry.add(new FloatDocValuesField(LuceneFieldNames.FIELD_BOOST, 1.0f));
        entry.add(new StringField(FIELD_DOC_URI, document.getURI().toString(), Field.Store.YES));
        return entry;
    }

    /** The configuration of the field's type decides whether the text is stored, then the field itself. */
    private static Field.Store storeOf(final PlainTextField field, final @Nullable LuceneConfig config) {
        final FieldType type = config == null ? null : config.getFieldType(field.getName());
        final Field.Store configured = type == null ? null : type.getStore();
        return configured == null ? field.getStore() : configured;
    }

    /** Writes the open entry. */
    void write() {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            writer.addDocument(pending);
        } catch (final IOException e) {
            LOG.warn("An exception was caught while indexing document: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            pending = null;
        }
    }

    /**
     * Searches the added text.
     *
     * @param context the xquery context
     * @param uris the documents and collections to search; a collection ends with "/"
     * @param queryText the query
     * @param fieldsToGet the fields to return, or null for those the query names
     * @param options the search options
     *
     * @return search report
     *
     * @throws XPathException if an error occurs executing the query
     * @throws IOException if an I/O error occurs
     */
    NodeImpl search(final XQueryContext context, final List<String> uris, final String queryText,
            final String @Nullable [] fieldsToGet, final QueryOptions options) throws XPathException, IOException {
        return index.withSearcher(searcher -> {
            final QueryParserWrapper parser =
                    new ClassicQueryParserWrapper("", IndexQueryAnalyzer.forQuery(index.getDefaultAnalyzer()));
            options.configureParser(parser.getConfiguration());
            final Query query = options.applyPhraseAsNear(parser.parse(queryText));

            final String[] fields = fieldsToGet == null
                    ? LuceneUtil.extractFields(query, searcher.searcher().getIndexReader())
                    : fieldsToGet;

            context.pushDocumentContext();
            try {
                final MemTreeBuilder builder = context.getDocumentBuilder();
                builder.startDocument();
                final int nodeNr = builder.startElement("", "results", "results", null);
                searcher.searcher().search(query,
                        new HitCollector(uris, builder, fields, new PlainTextHighlighter(query)));
                builder.endElement();
                return builder.getDocument().getNode(nodeNr);
            } finally {
                context.popDocumentContext();
            }
        });
    }

    /**
     * Reads the stored text of a field.
     *
     * @param docId the id of the document the text was added for
     * @param field the name of the field
     *
     * @return the text, or null if the document has no such field or its text is not stored
     *
     * @throws IOException if an I/O error occurs
     */
    @Nullable String getFieldContent(final int docId, final String field) throws IOException {
        final List<String> names = LuceneFieldNames.fieldNames(field);
        final BooleanQuery.Builder anyKind = new BooleanQuery.Builder();
        for (final String name : names) {
            anyKind.add(new FieldExistsQuery(name), BooleanClause.Occur.SHOULD);
        }
        final Query query = new BooleanQuery.Builder()
                .add(IntField.newExactQuery(FIELD_DOC_ID, docId), BooleanClause.Occur.MUST)
                .add(anyKind.build(), BooleanClause.Occur.MUST)
                .build();
        try {
            return index.withSearcher(searcher -> {
                final TopDocs topDocs = searcher.searcher().search(query, 1);
                if (topDocs.totalHits.value() == 0) {
                    return null;
                }
                final Document entry =
                        searcher.searcher().storedFields().document(topDocs.scoreDocs[0].doc, Set.copyOf(names));
                return names.stream().map(entry::get).filter(Objects::nonNull).findFirst().orElse(null);
            });
        } catch (final XPathException e) {
            throw new IOException("Unexpected XPath error in getFieldContent", e);
        }
    }

    /** Writes each hit in a document the user may read as a {@code <search>} element. */
    private final class HitCollector implements Collector {

        private final List<String> uris;
        private final MemTreeBuilder builder;
        private final String[] fields;
        private final PlainTextHighlighter highlighter;

        private HitCollector(final List<String> uris, final MemTreeBuilder builder, final String[] fields,
                final PlainTextHighlighter highlighter) {
            this.uris = uris;
            this.builder = builder;
            this.fields = fields;
            this.highlighter = highlighter;
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE;
        }

        @Override
        public LeafCollector getLeafCollector(final LeafReaderContext context) {
            final LeafReader reader = context.reader();
            return new LeafCollector() {
                private Scorable scorer;

                @Override
                public void setScorer(final Scorable scorer) {
                    this.scorer = scorer;
                }

                @Override
                public void collect(final int docNum) throws IOException {
                    writeIfReadable(reader.storedFields().document(docNum), scorer.score());
                }
            };
        }

        private void writeIfReadable(final Document entry, final float score) throws IOException {
            final String uri = entry.get(FIELD_DOC_URI);
            if (!isRequested(uri)) {
                return;
            }
            // opening the document checks that the user may read it
            try (final LockedDocument document =
                         broker.getXMLResource(XmldbURI.createInternal(uri), LockMode.READ_LOCK)) {
                if (document != null) {
                    writeHit(entry, uri, score);
                }
            } catch (final PermissionDeniedException e) {
                // the hit is dropped, so that its content does not leak; logged to explain a partial result
                LOG.debug("Lucene search hit dropped due to permission denial on document {}: {}",
                        uri, e.getMessage());
            }
        }

        /** Whether the document is one of those asked for, or in one of the collections. */
        private boolean isRequested(final @Nullable String uri) {
            if (uri == null) {
                LOG.error("docUri is null.");
                return false;
            }
            return uris.stream().anyMatch(uri::startsWith);
        }

        private void writeHit(final Document entry, final String uri, final float score) throws IOException {
            final AttributesImpl attributes = new AttributesImpl();
            attributes.addAttribute("", "uri", "uri", "CDATA", uri);
            attributes.addAttribute("", "score", "score", "CDATA", Float.toString(score));
            builder.startElement("", "search", "search", attributes);
            for (final String field : fields) {
                writeField(entry, field);
            }
            builder.endElement();
        }

        private void writeField(final Document entry, final String field) throws IOException {
            final String[] contents = LuceneFieldNames.fieldNames(field).stream()
                    .flatMap(name -> Arrays.stream(entry.getValues(name)))
                    .toArray(String[]::new);
            final AttributesImpl attributes = new AttributesImpl();
            attributes.addAttribute("", "name", "name", "CDATA", field);
            for (final String content : contents) {
                // stored text is highlighted with the analyzer that indexed it
                final List<Offset> offsets = highlighter.getOffsets(field, content, index.getDefaultAnalyzer());
                builder.startElement("", "field", "field", attributes);
                highlighter.highlight(content, offsets, builder);
                builder.endElement();
            }
        }
    }
}
