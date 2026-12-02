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

/**
 * Finds the {@code for} clauses whose {@code where} clause is a filter in disguise and moves it into a predicate, see
 * {@link WhereToFilter}, and the predicates that are a quantified match and moves the call into a predicate of the path,
 * see {@link QuantifiedToFilter}, and the steps whose predicate is an {@code or} and makes them a union, see
 * {@link OrToUnion}. It runs before the {@link Optimizer} and is followed by an analysis of the whole expression,
 * so that the optimizer sees the moved condition as it sees any predicate: the comparison has to be analyzed as a step
 * predicate, not as a condition over a variable, for the index rewriters to recognize it.
 */
public class WhereFilterRewriter extends DefaultExpressionVisitor {

    private boolean hasRewritten = false;

    /**
     * @return true if an expression was rewritten, and the whole expression has to be analyzed again
     */
    public boolean hasRewritten() {
        return hasRewritten;
    }

    @Override
    public void visitForExpression(final ForExpr forExpr) {
        if (WhereToFilter.rewrite(forExpr)) {
            hasRewritten = true;
        }
        super.visitForExpression(forExpr);
    }

    @Override
    public void visitPathExpr(final PathExpr expression) {
        if (OrToUnion.rewrite(expression)) {
            hasRewritten = true;
        }
        super.visitPathExpr(expression);
    }

    @Override
    public void visitPredicate(final Predicate predicate) {
        if (QuantifiedToFilter.rewrite(predicate)) {
            hasRewritten = true;
        }
        if (OrToUnion.rewrite(predicate)) {
            hasRewritten = true;
        }
        super.visitPredicate(predicate);
    }
}
