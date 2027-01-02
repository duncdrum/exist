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
import org.apache.lucene.document.IntField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.FieldExistsQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;
import org.exist.collections.Collection;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.numbering.NodeId;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.DBBroker;
import org.exist.util.LockException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * The entries an index keeps in Lucene, by the document and the node they belong to. An entry is one Lucene document.
 * It belongs to a node, or, if {@code ft:index} made it, only to a document: such an entry cannot be built again from
 * the stored document, so a reindex has to keep it.
 *
 * <p>This is the only class that removes entries.</p>
 */
public final class IndexEntries {

    /**
     * How many documents one delete covers while a collection is reindexed.
     * Can be overridden via -Dexist.lucene.reindex.delete.batchClauses=N.
     */
    private static final String REINDEX_DELETE_BATCH_PROPERTY = "exist.lucene.reindex.delete.batchClauses";
    private static final int DEFAULT_REINDEX_DELETE_DOCID_BATCH_SIZE = 256;

    private static final Logger LOG = LuceneIndexWorker.LOG;

    private final LuceneIndex index;

    public IndexEntries(final LuceneIndex index) {
        this.index = index;
    }

    /** Removes all entries of a document. */
    public void removeDocument(final int docId) {
        remove(ofDocument(docId));
    }

    /** Removes the entries of a document's nodes, and keeps those {@code ft:index} made. */
    public void removeNodesOfDocument(final int docId) {
        remove(onlyNodes(ofDocument(docId)));
    }

    /** Removes the entries {@code ft:index} made for the document that had this path at the time. */
    public void removeByPath(final String documentUri) {
        remove(new TermQuery(new Term(LuceneFieldNames.FIELD_DOC_URI, documentUri)));
    }

    /** Removes the entries of single nodes of a document. */
    public void removeNodes(final int docId, final Set<NodeId> nodeIds) {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            final Query ofDocument = ofDocument(docId);
            for (final NodeId nodeId : nodeIds) {
                final BytesRef id = new BytesRef(LuceneUtil.encodeNodeIdWithUnits(nodeId));
                writer.deleteDocuments(both(ofDocument, new TermQuery(new Term(LuceneFieldNames.FIELD_NODE_ID, id))));
            }
        } catch (final IOException e) {
            LOG.warn("Error while deleting lucene index entries: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
        }
    }

    /**
     * Removes the entries of all documents directly in a collection.
     *
     * @param collection the collection
     * @param broker the broker to read the collection with
     * @param onlyNodes whether to keep the entries {@code ft:index} made
     */
    public void removeCollection(final Collection collection, final DBBroker broker, final boolean onlyNodes) {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            if (onlyNodes) {
                removeNodesInBatches(writer, collection, broker);
            } else {
                for (final Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                    writer.deleteDocuments(ofDocument(i.next().getDocId()));
                }
            }
        } catch (final IOException | PermissionDeniedException | LockException e) {
            LOG.error("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
        }
    }

    private static void removeNodesInBatches(final IndexWriter writer, final Collection collection,
            final DBBroker broker) throws IOException, PermissionDeniedException, LockException {
        final long start = System.nanoTime();
        final int batchSize = resolveReindexDeleteBatchClauses();
        // reused across batches to keep transient allocations down on large collections
        final List<BytesRef> batch = new ArrayList<>(batchSize);
        int documents = 0;
        int batches = 0;
        for (final Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
            batch.add(new BytesRef(Integer.toString(i.next().getDocId())));
            documents++;
            if (batch.size() >= batchSize) {
                writer.deleteDocuments(reindexNodeDeleteQueryForDocIds(batch));
                batches++;
                batch.clear();
            }
        }
        final int trailing = batch.size();
        if (trailing > 0) {
            writer.deleteDocuments(reindexNodeDeleteQueryForDocIds(batch));
            batches++;
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("Reindex node-delete phase=removeCollection collection={} docsSeen={} batchDeletes={} "
                            + "effectiveBatchSize={} trailingBatchSize={} elapsedMs={}",
                    collection.getURI(), documents, batches, batchSize, trailing,
                    (System.nanoTime() - start) / 1_000_000L);
        }
    }

    private void remove(final Query query) {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            writer.deleteDocuments(query);
        } catch (final IOException e) {
            LOG.warn("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
        }
    }

    private static Query ofDocument(final int docId) {
        return IntField.newExactQuery(LuceneFieldNames.FIELD_DOC_ID, docId);
    }

    /** The entries {@code ft:index} made have no node id. */
    private static Query onlyNodes(final Query query) {
        return both(query, new FieldExistsQuery(LuceneFieldNames.FIELD_NODE_ID_DV));
    }

    private static Query both(final Query first, final Query second) {
        return new BooleanQuery.Builder()
                .add(first, BooleanClause.Occur.MUST)
                .add(second, BooleanClause.Occur.MUST)
                .build();
    }

    /** Package-private so that a unit test can pin the shape of the query. */
    static Query reindexNodeDeleteQueryForDocIds(final List<BytesRef> docIdTerms) {
        return onlyNodes(new TermInSetQuery(LuceneFieldNames.FIELD_DOC_ID_KEYWORD, docIdTerms));
    }

    private static int resolveReindexDeleteBatchClauses() {
        final int maxClauses = IndexSearcher.getMaxClauseCount();
        final int configured =
                Integer.getInteger(REINDEX_DELETE_BATCH_PROPERTY, DEFAULT_REINDEX_DELETE_DOCID_BATCH_SIZE);
        final int effective = clampReindexDeleteBatchClauses(configured, maxClauses);
        if (effective != configured) {
            LOG.debug("Clamped {} from {} to {} (allowed range: 1..{})",
                    REINDEX_DELETE_BATCH_PROPERTY, configured, effective, maxClauses);
        }
        return effective;
    }

    static int clampReindexDeleteBatchClauses(final int configured, final int maxClauses) {
        return Math.max(1, Math.min(configured, maxClauses));
    }
}
