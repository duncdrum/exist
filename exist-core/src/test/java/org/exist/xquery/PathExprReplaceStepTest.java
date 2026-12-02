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

import org.junit.jupiter.api.Test;

import static org.easymock.EasyMock.*;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link PathExpr#replaceStep(Expression, Expression)} replaces the step it is given and fails for an expression that is
 * not a step of the path, where {@link PathExpr#replace(Expression, Expression)} does nothing.
 */
class PathExprReplaceStepTest {

    private static PathExpr pathOf(final XQueryContext context, final Expression... steps) {
        final PathExpr path = new PathExpr(context);
        for (final Expression step : steps) {
            path.add(step);
        }
        return path;
    }

    private static XQueryContext context() {
        final XQueryContext context = mock(XQueryContext.class);
        expect(context.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID).anyTimes();
        replay(context);
        return context;
    }

    @Test
    void replacesTheStepInItsPlace() {
        final Expression first = niceMock(Expression.class);
        final Expression second = niceMock(Expression.class);
        final Expression third = niceMock(Expression.class);
        final Expression replacement = niceMock(Expression.class);
        replay(first, second, third, replacement);
        final PathExpr path = pathOf(context(), first, second, third);

        path.replaceStep(second, replacement);

        assertSame(first, path.getExpression(0));
        assertSame(replacement, path.getExpression(1));
        assertSame(third, path.getExpression(2));
    }

    @Test
    void failsForAnExpressionThatIsNotAStep() {
        final Expression step = niceMock(Expression.class);
        final Expression other = niceMock(Expression.class);
        final Expression replacement = niceMock(Expression.class);
        replay(step, other, replacement);
        final PathExpr path = pathOf(context(), step);

        assertThrows(IllegalStateException.class, () -> path.replaceStep(other, replacement));
        assertSame(step, path.getExpression(0));
    }
}
