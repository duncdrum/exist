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
package org.exist.xquery;

import org.exist.dom.persistent.ContextItem;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.NodeProxy;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.VirtualNodeSet;
import org.exist.numbering.NodeId;
import org.jspecify.annotations.Nullable;

/**
 * Selects the descendants of the nodes in a context set. Within a predicate, each node selected carries every context
 * node above it, not only the nearest: the context nodes may lie inside each other.
 *
 * @author <a href="mailto:wolfgang@exist-db.org">Wolfgang Meier</a>
 */
public class DescendantSelector implements NodeSelector {

    protected final NodeSet context;
    protected final int contextId;
    private final boolean includeSelf;
    private @Nullable Boolean nested;

    public DescendantSelector(final NodeSet contextSet, final int contextId) {
        this(contextSet, contextId, false);
    }

    protected DescendantSelector(final NodeSet contextSet, final int contextId, final boolean includeSelf) {
        this.context = contextSet;
        this.contextId = contextId;
        this.includeSelf = includeSelf;
    }

    @Override
    public NodeProxy match(final DocumentImpl doc, final NodeId nodeId) {
        // built before the lookup: on a large context set this is measurably faster than building it afterwards
        final NodeProxy selected = new NodeProxy(null, doc, nodeId);
        final NodeProxy nearest = context.parentWithChild(doc, nodeId, false, includeSelf);
        if (nearest == null) {
            return null;
        }
        // the nodes of a set come from one expression: if this one has no context to hand on, none has
        if (contextId == Expression.NO_CONTEXT_ID && nearest.getContext() == null || !isNested()) {
            NodeProxy.propagatePredicateContextFrom(selected, nearest, contextId);
            return selected;
        }
        return NodeProxy.selected(doc, nodeId, contextFrom(doc, nearest));
    }

    private @Nullable ContextItem contextFrom(final DocumentImpl doc, final NodeProxy nearest) {
        ContextItem chain = null;
        for (NodeProxy contextNode = nearest; contextNode != null; contextNode = outer(doc, contextNode)) {
            chain = ContextItem.foundFrom(chain, contextNode, contextId);
        }
        return chain;
    }

    private @Nullable NodeProxy outer(final DocumentImpl doc, final NodeProxy contextNode) {
        final NodeId parentId = contextNode.getNodeId().getParentId();
        return (parentId == null) ? null : context.parentWithChild(doc, parentId, false, true);
    }

    private boolean isNested() {
        if (nested == null) {
            nested = context instanceof VirtualNodeSet || hasNestedNodes(context);
        }
        return nested;
    }

    /**
     * Whether a node of the set may lie inside another one. In document order, a node with descendants in the set is
     * followed by one of them, so neighbours tell. A set in another order counts as nested.
     */
    private static boolean hasNestedNodes(final NodeSet set) {
        NodeProxy previous = null;
        for (final NodeProxy node : set) {
            if (previous != null && (node.compareTo(previous) < 0 || isInside(node, previous))) {
                return true;
            }
            previous = node;
        }
        return false;
    }

    private static boolean isInside(final NodeProxy node, final NodeProxy other) {
        return node.getOwnerDocument().getDocId() == other.getOwnerDocument().getDocId()
                && (other.getNodeId() == NodeId.DOCUMENT_NODE || node.getNodeId().isDescendantOf(other.getNodeId()));
    }
}
