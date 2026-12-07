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

import org.exist.xquery.value.Type;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The type that a key is cast to, by the type of a configuration and whether it has a converter. */
class KeyDomainTest {

    private static int keyType(final int declared, final boolean converted) {
        return KeyDomain.of(declared, converted).keyType(declared);
    }

    @Test
    void numericKeysAreDoubles() {
        for (final int declared : new int[] {Type.INTEGER, Type.BYTE, Type.DECIMAL, Type.FLOAT, Type.DOUBLE}) {
            assertEquals(Type.DOUBLE, keyType(declared, false), Type.getTypeName(declared));
        }
    }

    @Test
    void aConverterIsGivenTheKeyAsTheConfiguredTypeWritesIt() {
        assertEquals(Type.INTEGER, keyType(Type.INTEGER, true));
        assertEquals(Type.INTEGER, keyType(Type.BYTE, true));
        assertEquals(Type.DECIMAL, keyType(Type.DECIMAL, true));
        assertEquals(Type.FLOAT, keyType(Type.FLOAT, true));
    }

    @Test
    void otherTypesDoNotDependOnAConverter() {
        for (final boolean converted : new boolean[] {false, true}) {
            assertEquals(Type.STRING, keyType(Type.TOKEN, converted));
            assertEquals(Type.DATE, keyType(Type.DATE, converted));
            assertEquals(Type.ANY_URI, keyType(Type.ANY_URI, converted));
        }
    }
}
