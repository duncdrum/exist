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

import org.exist.xquery.Constants.Comparison;
import org.exist.xquery.value.StringValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A comparison resets each operand once: twice would double the work with each comparison nested in a predicate.
 */
class GeneralComparisonResetTest {

    private final XQueryContext context = new XQueryContext();

    private static final class CountingLiteral extends LiteralValue {
        private int resets = 0;

        CountingLiteral(final XQueryContext context) {
            super(context, new StringValue("hit"));
        }

        @Override
        public void resetState(final boolean postOptimization) {
            resets++;
            super.resetState(postOptimization);
        }
    }

    @Test
    void resetsEachOperandOnce() {
        final CountingLiteral left = new CountingLiteral(context);
        final CountingLiteral right = new CountingLiteral(context);

        new GeneralComparison(context, left, right, Comparison.EQ).resetState(false);

        assertEquals(1, left.resets);
        assertEquals(1, right.resets);
    }
}
