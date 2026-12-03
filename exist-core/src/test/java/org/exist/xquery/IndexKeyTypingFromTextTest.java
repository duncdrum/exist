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

import org.exist.xquery.IndexKeyTyping.Kind;
import org.exist.xquery.value.Type;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which comparisons a typed index may answer from the text of a node as it was written, which it keeps beside the typed
 * value.
 */
class IndexKeyTypingFromTextTest {

    private static boolean answersFromText(final Kind kind, final int indexType, final int... keyTypes) {
        return IndexKeyTyping.answersFromText(kind, indexType, keyTypes);
    }

    @Test
    void stringKeyOnTypedIndexIsAnsweredFromTheText() {
        for (final Kind kind : Kind.values()) {
            assertTrue(answersFromText(kind, Type.DATE, Type.STRING), kind.name());
            assertTrue(answersFromText(kind, Type.INTEGER, Type.UNTYPED_ATOMIC), kind.name());
            assertTrue(answersFromText(kind, Type.DOUBLE, Type.ANY_URI), kind.name());
        }
        assertTrue(answersFromText(Kind.GENERAL, Type.DATE, Type.STRING, Type.UNTYPED_ATOMIC));
    }

    @Test
    void typedKeyIsNotAnsweredFromTheText() {
        assertFalse(answersFromText(Kind.GENERAL, Type.DATE, Type.DATE));
        assertFalse(answersFromText(Kind.GENERAL, Type.INTEGER, Type.STRING, Type.INTEGER), "every key must be text");
        assertFalse(answersFromText(Kind.VALUE, Type.INTEGER, Type.INTEGER));
    }

    @Test
    void indexThatComparesTextKeepsNoSecondText() {
        assertFalse(answersFromText(Kind.GENERAL, Type.STRING, Type.STRING));
        assertFalse(answersFromText(Kind.GENERAL, Type.ITEM, Type.STRING));
        assertFalse(answersFromText(Kind.GENERAL, Type.ANY_URI, Type.STRING));
        assertFalse(answersFromText(Kind.GENERAL, Type.UNTYPED_ATOMIC, Type.STRING));
    }

    @Test
    void valueComparisonFromTheTextTakesOneItem() {
        assertFalse(answersFromText(Kind.VALUE, Type.DATE, Type.STRING, Type.STRING));
        assertFalse(answersFromText(Kind.GENERAL, Type.DATE), "no key, nothing to find");
    }
}
