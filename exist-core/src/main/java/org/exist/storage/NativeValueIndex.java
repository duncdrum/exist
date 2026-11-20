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

import com.evolvedbinary.j8fu.function.FunctionE;
import com.ibm.icu.text.Collator;
import net.jcip.annotations.GuardedBy;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.EXistException;
import org.exist.dom.TypedQNameComparator;
import org.exist.dom.persistent.*;
import org.exist.dom.QName;
import org.exist.collections.Collection;
import org.exist.indexing.AbstractStreamListener;
import org.exist.indexing.IndexUtils;
import org.exist.indexing.IndexWorker;
import org.exist.indexing.StreamListener;
import org.exist.numbering.NodeId;
import org.exist.storage.btree.BTreeCallback;
import org.exist.storage.btree.BTreeException;
import org.exist.storage.btree.DBException;
import org.exist.storage.btree.IndexQuery;
import org.exist.storage.btree.Value;
import org.exist.storage.index.BFile;
import org.exist.storage.io.VariableByteArrayInput;
import org.exist.storage.io.VariableByteInput;
import org.exist.storage.io.VariableByteOutputStream;
import org.exist.storage.lock.LockManager;
import org.exist.storage.lock.ManagedLock;
import org.exist.storage.txn.Txn;
import org.exist.xquery.Constants;
import org.exist.xquery.Constants.Comparison;
import org.exist.xquery.Constants.StringTruncationOperator;
import org.exist.xquery.TerminatedException;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryWatchDog;
import org.exist.xquery.value.AtomicValue;
import org.exist.xquery.value.StringValue;
import org.exist.xquery.value.Type;
import org.exist.util.*;

import org.w3c.dom.Node;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Maintains the ID and IDREF index ({@code values.dbx}): which attribute nodes carry which ID or IDREF value, per collection.
 * (Prototype: the configured legacy range indexes are gone, only the ID part is left.)
 *
 * key =&gt; [indexType 0x0, collectionId, atomicValue]; value =&gt; [documentNodes+], see {@link SimpleValue}.
 * The atomic value is typed {@link Type#ID} or {@link Type#IDREF}.
 */
public class NativeValueIndex implements ContentLoadingObserver {

    private final static Logger LOG = LogManager.getLogger(NativeValueIndex.class);

    public static final String FILE_NAME = "values.dbx";
    public static final short FILE_FORMAT_VERSION_ID = 15;
    public static final String FILE_KEY_IN_CONFIG = "db-connection.values";

    private static final double DEFAULT_VALUE_CACHE_GROWTH = 1.25;
    private static final double DEFAULT_VALUE_VALUE_THRESHOLD = 0.04;

    private static final int LENGTH_VALUE_TYPE = 1; //sizeof byte
    private static final int LENGTH_NODE_IDS = 4; //sizeof int

    public static final int OFFSET_COLLECTION_ID = 0;
    public static final int OFFSET_VALUE_TYPE = OFFSET_COLLECTION_ID + Collection.LENGTH_COLLECTION_ID; //2
    public static final int OFFSET_DATA = OFFSET_VALUE_TYPE + NativeValueIndex.LENGTH_VALUE_TYPE; //3

    public final static String INDEX_CASE_SENSITIVE_ATTRIBUTE = "caseSensitive";
    public final static String PROPERTY_INDEX_CASE_SENSITIVE = "indexer.case-sensitive";

    /**
     * The broker that is using this value index.
     */
    private final DBBroker broker;

    /**
     * The data-store for this value index.
     */
    @GuardedBy("dbValues#getLock()") final BFile dbValues;
    private final Configuration config;

    /**
     * A collection of key-value pairs that pending modifications for this value index.
     * The keys are {@link org.exist.xquery.value.AtomicValue atomic values}
     * that implement {@link Indexable Indexable}.
     * The values are {@link org.exist.util.LongLinkedList lists} containing the nodes GIDs
     * (global identifiers).
     */
    private final PendingChanges<AtomicValue> pendingGeneric = new PendingChanges<>(IndexType.GENERIC);

    private final LockManager lockManager;

    /**
     * The current document.
     */
    private DocumentImpl doc;

    /**
     * Work output Stream that should be cleared before every use.
     */
    private VariableByteOutputStream os = new VariableByteOutputStream();

    public NativeValueIndex(final DBBroker broker, final byte id, final Path dataDir, final Configuration config) throws DBException {
        this.broker = broker;
        this.lockManager = broker.getBrokerPool().getLockManager();
        this.config = config;
        final double cacheGrowth = NativeValueIndex.DEFAULT_VALUE_CACHE_GROWTH;
        final double cacheValueThresHold = NativeValueIndex.DEFAULT_VALUE_VALUE_THRESHOLD;
        BFile nativeFile = (BFile) config.getProperty(getConfigKeyForFile());
        if (nativeFile == null) {
            //use inheritance
            final Path file = dataDir.resolve(getFileName());
            LOG.debug("Creating '{}'...", FileUtils.fileName(file));
            nativeFile = new BFile(broker.getBrokerPool(), id, FILE_FORMAT_VERSION_ID, false, file,
                    broker.getBrokerPool().getCacheManager(), cacheGrowth,
                    cacheValueThresHold);
            config.setProperty(getConfigKeyForFile(), nativeFile);
        }
        this.dbValues = nativeFile;

        broker.addContentLoadingObserver(getInstance());
    }

    private String getFileName() {
        return (FILE_NAME);
    }

    private String getConfigKeyForFile() {
        return (FILE_KEY_IN_CONFIG);
    }

    private NativeValueIndex getInstance() {
        return (this);
    }

    @Override
    public void setDocument(final DocumentImpl document) {
        final boolean documentChanged = (this.doc == null && document != null) || this.doc.getDocId() != document.getDocId();
        if(!pendingGeneric.changes.isEmpty() && documentChanged) {
            LOG.error("Document changed, but there were {} changes pending. These have been dropped!", pendingGeneric.changes.size());
            pendingGeneric.changes.clear();
        }
        this.doc = document;
    }

    private <T> void store(final PendingChanges<T> pending, final T key, final NodeId value, final boolean remove) {
        if (!remove) {
            final List<NodeId> buf;
            //Is this indexable value already pending ?
            if (pending.changes.containsKey(key)) {
                buf = pending.changes.get(key);
            } else {
                //Create a NodeId list
                buf = new ArrayList<>(8);
                pending.changes.put(key, buf);
            }
            //Add node's NodeId to the list
            buf.add(value);
        } else {
            if (!pending.changes.containsKey(key)) {
                pending.changes.put(key, null);
            }
        }
    }

    @Override
    public void storeAttribute(final AttrImpl attr, final NodePath currentPath, final RangeIndexSpec spec, final boolean remove) {
        // configured indexes are gone: only IDs are stored, by the caller, through the method below
    }

    public void storeAttribute(final AttrImpl attr, final String value, final int xpathType, final IndexType indexType, final boolean remove) {
        if (doc != null && doc.getDocId() != attr.getOwnerDocument().getDocId()) {
            throw new IllegalArgumentException("Document id ('" + doc.getDocId() + "') and proxy id ('" + attr.getOwnerDocument().getDocId() + "') differ !");
        }

        final AtomicValue atomic = convertToAtomic(xpathType, value);
        if (atomic == null) {
            //Ignore if the value can't be successfully atomized
            //(this is logged elsewhere)
            return;
        }

        switch(indexType) {
            case GENERIC:
                store(pendingGeneric, atomic, attr.getNodeId(), remove);
                break;

            default:
                throw new IllegalArgumentException();
        }
    }

    @Override
    public void storeText(final TextImpl node, final NodePath currentPath) {
        //no-op
    }

    @Override
    public void removeNode(final NodeHandle node, final NodePath currentPath, final String content) {
        //no-op
    }

    @Override
    public void sync() {
        try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {
            dbValues.flush();
        } catch (final LockException e) {
            LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
            //TODO : throw an exception ? -pb
        } catch (final DBException e) {
            LOG.error(e.getMessage(), e);
            //TODO : throw an exception ? -pb
        }
    }

    @Override
    public void flush() {
        if (doc == null || pendingGeneric.changes.isEmpty()) {
            return;
        }
        final int collectionId = this.doc.getCollection().getId();

        flush(pendingGeneric, key -> new SimpleValue(collectionId, (Indexable) key));
    }

    private <T> void flush(final PendingChanges<T> pending, final FunctionE<T, Value, EXistException> dbKeyFn) {
        final VariableByteOutputStream nodeIdOs = new VariableByteOutputStream();

        for (final Map.Entry<T, List<NodeId>> entry : pending.changes.entrySet()) {
            final T key = entry.getKey();

            final List<NodeId> gids = entry.getValue();
            final int gidsCount = gids.size();

            //Don't forget this one
            FastQSort.sort(gids, 0, gidsCount - 1);
            os.clear();
            os.writeInt(this.doc.getDocId());
            os.writeInt(gidsCount);

            //Compute the GID list
            try {
                NodeId previous = null;
                for (final NodeId nodeId : gids) {
                    previous = nodeId.write(previous, nodeIdOs);
                }

                final byte[] nodeIdsData = nodeIdOs.toByteArray();

                // clear the buf for the next iteration
                nodeIdOs.clear();

                // Write length of node IDs (bytes)
                os.writeFixedInt(nodeIdsData.length);

                // write the node IDs
                os.write(nodeIdsData);

            } catch (final IOException e) {
                LOG.warn("IO error while writing range index: {}", e.getMessage(), e);
                //TODO : throw exception?
            }

            try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {
                final Value v = dbKeyFn.apply(key);

                if (dbValues.append(v, os.data()) == BFile.UNKNOWN_ADDRESS) {
                    LOG.warn("Could not append index data for key '{}'", key);
                    //TODO : throw exception ?
                }
            } catch (final EXistException | IOException e) {
                LOG.error(e.getMessage(), e);
            } catch (final LockException e) {
                LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
                //TODO : return ?
            } catch (final ReadOnlyException e) {
                LOG.warn(e.getMessage(), e);

                //Return without clearing the pending entries
                return;
            } finally {
                os.clear();
            }
        }
        pending.changes.clear();
    }

    @Override
    public void remove() {
        if (doc == null || pendingGeneric.changes.isEmpty()) {
            return;
        }

        final int collectionId = this.doc.getCollection().getId();

        remove(pendingGeneric, key -> new SimpleValue(collectionId, (Indexable) key));
    }

    private <T> void remove(final PendingChanges<T> pending, final FunctionE<T, Value, EXistException> dbKeyFn) {
        final VariableByteOutputStream nodeIdOs = new VariableByteOutputStream();
        for (final Map.Entry<T, List<NodeId>> entry : pending.changes.entrySet()) {
            final T key = entry.getKey();
            final List<NodeId> storedGIDList = entry.getValue();
            final List<NodeId> newGIDList = new ArrayList<>();
            os.clear();

            try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {

                //Compute a key for the value
                final Value searchKey = dbKeyFn.apply(key);
                final Value value = dbValues.get(searchKey);

                //Does the value already has data in the index ?
                if (value != null) {

                    //Add its data to the new list
                    final VariableByteArrayInput is = new VariableByteArrayInput(value.getData());

                    while (is.available() > 0) {
                        final int storedDocId = is.readInt();
                        final int gidsCount = is.readInt();
                        final int size = is.readFixedInt();

                        if (storedDocId != this.doc.getDocId()) {

                            // data are related to another document:
                            // append them to any existing data
                            os.writeInt(storedDocId);
                            os.writeInt(gidsCount);
                            os.writeFixedInt(size);
                            is.copyRaw(os, size);
                        } else {

                            // data are related to our document:
                            // feed the new list with the GIDs
                            NodeId previous = null;

                            for (int j = 0; j < gidsCount; j++) {
                                final NodeId nodeId = broker.getBrokerPool().getNodeFactory().createFromStream(previous, is);
                                previous = nodeId;

                                // add the node to the new list if it is not
                                // in the list of removed nodes
                                if (!containsNode(storedGIDList, nodeId)) {
                                    newGIDList.add(nodeId);
                                }
                            }
                        }
                    }

                    //append the data from the new list
                    if (!newGIDList.isEmpty()) {
                        final int gidsCount = newGIDList.size();

                        //Don't forget this one
                        FastQSort.sort(newGIDList, 0, gidsCount - 1);
                        os.writeInt(this.doc.getDocId());
                        os.writeInt(gidsCount);

                        //Compute the new GID list
                        try {
                            NodeId previous = null;
                            for (final NodeId nodeId : newGIDList) {
                                previous = nodeId.write(previous, nodeIdOs);
                            }

                            final byte[] nodeIdsData = nodeIdOs.toByteArray();

                            // clear the buf for the next iteration
                            nodeIdOs.clear();

                            // Write length of node IDs (bytes)
                            os.writeFixedInt(nodeIdsData.length);

                            // write the node IDs
                            os.write(nodeIdsData);
                        } catch (final IOException e) {
                            LOG.warn("IO error while writing range index: {}", e.getMessage(), e);
                            //TODO : throw exception?
                        }
                    }

//                        if(os.data().size() == 0)
//                            dbValues.remove(value);
                    if (dbValues.update(value.getAddress(), searchKey, os.data()) == BFile.UNKNOWN_ADDRESS) {
                        LOG.error("Could not update index data for value '{}'", searchKey);
                        //TODO: throw exception ?
                    }
                } else {

                    if (dbValues.put(searchKey, os.data()) == BFile.UNKNOWN_ADDRESS) {
                        LOG.error("Could not put index data for value '{}'", searchKey);
                        //TODO : throw exception ?
                    }
                }
            } catch (final EXistException | IOException e) {
                LOG.error(e.getMessage(), e);
            } catch (final LockException e) {
                LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
                //TODO : return ?
            } finally {
                os.clear();
            }
        }
        pending.changes.clear();
    }

    private static boolean containsNode(final List<NodeId> list, final NodeId nodeId) {
        return list.stream().anyMatch(nodeId::equals);
    }

    @Override
    public void dropIndex(final Collection collection) {
        try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {

            flush();

            // remove the ID index of the collection
            final Value ref = new SimpleValue(collection.getId());
            dbValues.removeAll(null, new IndexQuery(IndexQuery.TRUNC_RIGHT, ref));
        } catch (final LockException e) {
            LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
        } catch (final BTreeException | IOException e) {
            LOG.error(e.getMessage(), e);
        }
    }

    @Override
    public void dropIndex(final DocumentImpl document) {
        final int collectionId = document.getCollection().getId();
        try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {
            dropIndex(document.getDocId(), pendingGeneric, key -> new SimpleValue(collectionId, (Indexable) key));
        } catch (final LockException e) {
            LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
        } catch (final IOException e) {
            LOG.error(e.getMessage(), e);
        } catch (final EXistException e) {
            LOG.warn("Exception while removing range index: {}", e.getMessage(), e);
        } finally {
            os.clear();
        }
    }

    private <T> void dropIndex(final int docId, final PendingChanges<T> pending, final FunctionE<T, Value, EXistException> dbKeyFn) throws EXistException, IOException {
        for (final Map.Entry<T, List<NodeId>> entry : pending.changes.entrySet()) {
            final T key = entry.getKey();

            //Compute a key for the indexed value in the collection
            final Value v = dbKeyFn.apply(key);
            final Value value = dbValues.get(v);

            if (value == null) {
                continue;
            }

            final VariableByteArrayInput is = new VariableByteArrayInput(value.getData());
            boolean changed = false;
            os.clear();

            while (is.available() > 0) {
                final int storedDocId = is.readInt();
                final int gidsCount = is.readInt();
                final int size = is.readFixedInt();

                if (storedDocId != docId) {

                    // data are related to another document:
                    // copy them (keep them)
                    os.writeInt(storedDocId);
                    os.writeInt(gidsCount);
                    os.writeFixedInt(size);
                    is.copyRaw(os, size);
                } else {

                    // data are related to our document:
                    // skip them (remove them)
                    is.skipBytes(size);
                    changed = true;
                }
            }

            //Store new data, if relevant
            if (changed) {

                if (os.data().size() == 0) {

                    // nothing to store:
                    // remove the existing key/value pair
                    dbValues.remove(v);
                } else {

                    // still something to store:
                    // modify the existing value for the key
                    if (dbValues.put(v, os.data()) == BFile.UNKNOWN_ADDRESS) {
                        LOG.error("Could not put index data for key '{}'", v);
                        //TODO : throw exception ?
                    }
                }
            }
        }
        pending.changes.clear();
    }

    /**
     * Finds the nodes (attributes) that carry the given ID or IDREF value.
     *
     * @param docs  the documents to search within
     * @param value the value, typed {@link Type#ID} or {@link Type#IDREF}
     * @return the matching attribute nodes
     * @throws TerminatedException if the process is terminated
     */
    public NodeSet find(final XQueryWatchDog watchDog, final DocumentSet docs, final Indexable value) throws TerminatedException {
        final NodeSet result = new NewArrayNodeSet();
        final SearchCallback cb = new SearchCallback(docs, null, result, false);
        for (final Iterator<Collection> iter = docs.getCollectionIterator(); iter.hasNext(); ) {
            final int collectionId = iter.next().getId();
            watchDog.proceed(null);
            try (final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeReadLock(dbValues.getLockName())) {
                dbValues.query(new IndexQuery(IndexQuery.EQ, new SimpleValue(collectionId, value)), cb);
            } catch (final EXistException | BTreeException | IOException e) {
                LOG.error(e.getMessage(), e);
            } catch (final LockException e) {
                LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
            }
        }
        return result;
    }



    /**
     * Converts a Value to an AtomicValue
     *
     * @param xpathType The type to convert the value to
     * @param value     The value to atomize
     * @return The converted value, or <code>null</null> if atomization failed or if the atomic value is not indexable
     */
    static @Nullable AtomicValue convertToAtomic(final int xpathType, @Nullable final String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }

        final AtomicValue atomic;
        if (Type.subTypeOf(xpathType, Type.STRING)) {
            try {
                atomic = new StringValue(value, xpathType, false);
            } catch (final XPathException e) {
                LOG.error(e);
                return null;
            }
        } else {
            try {
                atomic = new StringValue(value).convertTo(xpathType);
            } catch (final XPathException e) {
                LOG.warn("Node value '{}' cannot be converted to {}", value, Type.getTypeName(xpathType));
                return null;
            }
        }

        return atomic;
    }

    @Override
    public void closeAndRemove() throws DBException {
        try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {
            config.setProperty(getConfigKeyForFile(), null);
            dbValues.closeAndRemove();
        } catch (final LockException e) {
            LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
        }
    }

    @Override
    public void close() throws DBException {
        try(final ManagedLock<ReentrantLock> bfileLock = lockManager.acquireBtreeWriteLock(dbValues.getLockName())) {
            config.setProperty(getConfigKeyForFile(), null);
            dbValues.close();
        } catch (final LockException e) {
            LOG.warn("Failed to acquire lock for '{}'", FileUtils.fileName(dbValues.getFile()), e);
        }
    }

    @Override
    public void printStatistics() {
        dbValues.printStatistics();
    }

    @Override
    public String toString() {
        return this.getClass().getName() + " at " + FileUtils.fileName(dbValues.getFile()) + " owned by " + broker.toString();
    }

    //***************************************************************************
    //*
    //*     Private Callback Classes
    //*
    //***************************************************************************/

    private class SearchCallback implements BTreeCallback {
        private final DocumentSet docs;
        private final NodeSet contextSet;
        private final NodeSet result;
        private final boolean returnAncestor;

        public SearchCallback(final DocumentSet docs, final NodeSet contextSet, final NodeSet result, boolean returnAncestor) {
            this.docs = docs;
            this.contextSet = contextSet;
            this.result = result;
            this.returnAncestor = returnAncestor;
        }

        @Override
        public boolean indexInfo(final Value value, final long pointer) throws TerminatedException {
            final VariableByteInput is;
            try {
                is = dbValues.getAsStream(pointer);
            } catch (final IOException e) {
                LOG.error(e.getMessage(), e);
                return (true);
            }

            try {
                while (is.available() > 0) {
                    final int storedDocId = is.readInt();
                    final int gidsCount = is.readInt();
                    final int size = is.readFixedInt();
                    final DocumentImpl storedDocument = docs.getDoc(storedDocId);

                    //Exit if the document is not concerned
                    if (storedDocument == null) {
                        is.skipBytes(size);
                        continue;
                    }

                    //Process the nodes
                    NodeId previous = null;

                    for (int j = 0; j < gidsCount; j++) {
                        final NodeId nodeId = broker.getBrokerPool().getNodeFactory().createFromStream(previous, is);
                        previous = nodeId;
                        final NodeProxy storedNode = new NodeProxy(null, storedDocument, nodeId);

                        // if a context set is specified, we can directly check if the
                        // matching node is a descendant of one of the nodes
                        // in the context set.
                        if (contextSet != null) {
                            final int sizeHint = contextSet.getSizeHint(storedDocument);

                            if (returnAncestor) {
                                final NodeProxy parentNode = contextSet.get(storedNode);
                                if (parentNode != null) {
                                    result.add(parentNode, sizeHint);
                                }
                            } else {
                                result.add(storedNode, sizeHint);
                            }

                            // otherwise, we add all nodes without check
                        } else {
                            result.add(storedNode, Constants.NO_SIZE_HINT);
                        }
                    }
                }
            } catch (final IOException e) {
                LOG.error(e.getMessage(), e);
            }

            return false;
        }
    }


    //***************************************************************************
    //*
    //*     Other Private Classes
    //*
    //***************************************************************************/

    private final static class SimpleValue extends Value {
        static final int OFFSET_IDX_TYPE = 0;
        static final int LENGTH_IDX_TYPE = 1; //sizeof byte
        static final int OFFSET_COLLECTION_ID = OFFSET_IDX_TYPE + LENGTH_IDX_TYPE; //1
        static final int OFFSET_VALUE = OFFSET_COLLECTION_ID + Collection.LENGTH_COLLECTION_ID; // 3

        SimpleValue(final int collectionId) {
            len = LENGTH_IDX_TYPE + Collection.LENGTH_COLLECTION_ID;
            data = new byte[len];
            data[OFFSET_IDX_TYPE] = IndexType.GENERIC.val;
            ByteConversion.intToByte(collectionId, data, OFFSET_COLLECTION_ID);
            pos = OFFSET_IDX_TYPE;
        }

        SimpleValue(final int collectionId, final Indexable atomic) throws EXistException {
            data = atomic.serializeValue(OFFSET_VALUE);
            len = data.length;
            pos = OFFSET_IDX_TYPE;
            data[OFFSET_IDX_TYPE] = IndexType.GENERIC.val;
            ByteConversion.intToByte(collectionId, data, OFFSET_COLLECTION_ID);
        }

        public static Indexable deserialize(final byte[] data, final int start, final int len) throws EXistException {
            return ValueIndexFactory.deserialize(data, start + OFFSET_VALUE, len - OFFSET_VALUE);
        }
    }


    public enum IndexType {
        GENERIC((byte)0x0),
        ;
        final byte val;

        IndexType(final byte val) {
            this.val = val;
        }
    }

    private static class PendingChanges<K> {
        final IndexType indexType;
        final Map<K, List<NodeId>> changes = new TreeMap<>();

        PendingChanges(final IndexType indexType) {
            this.indexType = indexType;
        }
    }
}
