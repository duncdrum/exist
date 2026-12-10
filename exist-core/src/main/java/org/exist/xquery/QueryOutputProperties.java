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

import java.util.Properties;

/**
 * Output properties that, after a query has run, can tell apart what the query set over the caller's own settings
 * ({@code util:declare-option} and the {@code exist:serialize} option) from what it only asks for by default
 * ({@code declare option output:*}).
 */
public class QueryOutputProperties extends Properties {

    private static final long serialVersionUID = 1L;

    private final Properties overriding = new Properties();

    /** @return the properties the query set over whatever the caller had set */
    public Properties overriding() {
        return overriding;
    }
}
