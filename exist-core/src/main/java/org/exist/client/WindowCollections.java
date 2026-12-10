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
package org.exist.client;

import org.xmldb.api.base.Collection;
import org.xmldb.api.base.XMLDBException;

import java.util.ArrayList;
import java.util.List;

/**
 * The collection handles of a window that stays open while the client moves on: the one it was opened in, where its
 * document is saved and unlocked, and the one its queries run against.
 */
final class WindowCollections implements AutoCloseable {

    private final InteractiveClient client;
    private final Collection home;
    private Collection context;
    /** the other contexts picked so far; a query may still be running on one, so they close with the window */
    private final List<Collection> picked = new ArrayList<>();

    WindowCollections(final InteractiveClient client, final Collection home) {
        this.client = client;
        this.home = home;
        this.context = home;
    }

    Collection home() {
        return home;
    }

    Collection context() {
        return context;
    }

    /** Takes another context; a collection that does not exist leaves it as it was. */
    void select(final String path) throws XMLDBException {
        final Collection collection = client.openCollection(path);
        if (collection != null) {
            picked.add(collection);
            context = collection;
        }
    }

    @Override
    public void close() throws XMLDBException {
        for (final Collection collection : picked) {
            collection.close();
        }
        home.close();
    }
}
