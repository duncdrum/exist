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

import org.apache.lucene.index.BinaryDocValues;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.persistent.NodeSet;
import org.exist.numbering.NodeId;
import org.exist.storage.BrokerPool;
import org.exist.util.ByteConversion;

import org.jspecify.annotations.Nullable;
import java.io.IOException;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_NODE_ID;

/** Reads which node an entry of a segment stands for, for a listing of keys. */
final class NodeReader {

    private final BrokerPool pool;
    private final LeafReader leafReader;
    private final SortedNumericDocValues sortedDocIds;
    private final NumericDocValues numericDocIds;
    private final BinaryDocValues nodeIds;
    private final Bits liveDocs;

    NodeReader(final BrokerPool pool, final LeafReader leafReader) throws IOException {
        this.pool = pool;
        this.leafReader = leafReader;
        this.sortedDocIds = leafReader.getSortedNumericDocValues(FIELD_DOC_ID);
        this.numericDocIds = leafReader.getNumericDocValues(FIELD_DOC_ID);
        this.nodeIds = leafReader.getBinaryDocValues(FIELD_NODE_ID);
        this.liveDocs = leafReader.getLiveDocs();
    }

    /**
     * The document of an entry that a listing counts.
     *
     * @param luceneDoc the entry
     * @param docs the documents to list the keys of
     * @param nodes the nodes to restrict the listing to, or null
     * @return the document, or null if the entry was removed or is not of these documents and nodes
     */
    @Nullable DocumentImpl documentOf(final int luceneDoc, final DocumentSet docs, final @Nullable NodeSet nodes)
            throws IOException {
        if (liveDocs != null && !liveDocs.get(luceneDoc)) {
            return null;
        }
        final DocumentImpl doc = docs.getDoc(docId(luceneDoc));
        return doc != null && inContext(nodes, doc, luceneDoc) ? doc : null;
    }

    private int docId(final int luceneDoc) throws IOException {
        if (sortedDocIds != null && sortedDocIds.advanceExact(luceneDoc)) {
            return (int) sortedDocIds.nextValue();
        }
        if (numericDocIds != null && numericDocIds.advanceExact(luceneDoc)) {
            return (int) numericDocIds.longValue();
        }
        return leafReader.storedFields().document(luceneDoc).getField(FIELD_DOC_ID).numericValue().intValue();
    }

    private boolean inContext(final @Nullable NodeSet nodes, final DocumentImpl doc, final int luceneDoc)
            throws IOException {
        if (nodes == null || nodeIds == null || !nodeIds.advanceExact(luceneDoc)) {
            return true;
        }
        final BytesRef ref = nodeIds.binaryValue();
        final int units = ByteConversion.byteToShortH(ref.bytes, ref.offset);
        final NodeId nodeId = pool.getNodeFactory().createFromData(units, ref.bytes, ref.offset + 2);
        return nodes.get(doc, nodeId) != null;
    }
}
