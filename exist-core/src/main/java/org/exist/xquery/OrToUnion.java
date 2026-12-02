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

import org.exist.xquery.value.Type;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Rewrites a location step whose predicate is an {@code or}, {@code step[A or B]}, to the union of the step with each
 * condition, {@code (step[A] | step[B])}, when that gives the same items: each branch is a step with one condition, which
 * the index rewriters turn into a lookup as they do for any predicate, where the {@code or} as written is evaluated item
 * by item.
 *
 * <p>The step has to be a plain location step with this predicate as its only one: a second predicate would apply to
 * the items of the union and could be a position. The predicate has to be the {@code or} alone. Each condition has to be
 * a general or value comparison, or a call of an {@link Optimizable} function that gives a truth value (such as
 * {@code matches}), and it must not read the position or the size of the context: those are a condition's own in a branch of the union, but the
 * index cannot answer them anyway, and a number would be a position of its own. The allowlist is on purpose: an
 * expression of a kind not listed is left as written.</p>
 *
 * <p>The items are the same, in document order and without duplicates, which is what a union gives. What can differ is
 * the evaluation order: {@code or} need not evaluate its second condition for an item the first one keeps, and the union
 * evaluates each condition for every item, so a condition that raises an error raises it in the rewritten query only,
 * as the order of the operands of {@code or} allows.</p>
 */
final class OrToUnion {

    private OrToUnion() {
        // static helpers only
    }

    /**
     * Replaces each step of the path whose predicate is an {@code or} of conditions the index can answer with the union
     * of the step with each condition.
     *
     * @param path the path
     * @return true if a step was replaced, and the expression has to be analyzed again
     */
    static boolean rewrite(final PathExpr path) {
        boolean rewritten = false;
        for (int i = 0; i < path.getLength(); i++) {
            final Expression step = path.getExpression(i);
            if (step.getClass() == LocationStep.class) {
                final Union union = unionOf((LocationStep) step);
                if (union != null) {
                    path.replaceStep(step, union);
                    rewritten = true;
                }
            }
        }
        return rewritten;
    }

    /** The union of the step with each condition of its {@code or}, or null if the step is not one to rewrite. */
    private static @Nullable Union unionOf(final LocationStep step) {
        final Predicate[] predicates = step.getPredicates();
        if (predicates == null || predicates.length != 1 || predicates[0].getLength() != 1
                || !(singleStep(predicates[0].getExpression(0)) instanceof final OpOr or)) {
            return null;
        }
        final List<Expression> conditions = new ArrayList<>();
        addConditions(or, conditions);
        for (final Expression condition : conditions) {
            if (!isIndexCondition(condition)) {
                return null;
            }
        }
        final XQueryContext context = step.getContext();
        Union union = new Union(context, branch(step, conditions.get(0)), branch(step, conditions.get(1)));
        for (int i = 2; i < conditions.size(); i++) {
            // as the parser builds a | b | c: the union so far is the left operand
            final PathExpr left = new PathExpr(context);
            left.add(union);
            union = new Union(context, left, branch(step, conditions.get(i)));
        }
        return union;
    }

    /** The conditions of an {@code or}, with those of an {@code or} inside it, in the order they are written. */
    private static void addConditions(final Expression expression, final List<Expression> conditions) {
        final Expression inner = singleStep(expression);
        if (inner instanceof final OpOr or) {
            addConditions(or.getLeft(), conditions);
            addConditions(or.getRight(), conditions);
        } else {
            conditions.add(inner);
        }
    }

    /**
     * Whether the index can answer the condition in a predicate of its own: a comparison, or a call of an
     * {@link Optimizable} function whose signature gives a truth value, that does not read the position. The type an
     * expression reports is no help here: in a predicate a comparison or a call such as {@code matches} reports nodes,
     * the items it keeps, although its value is a truth value.
     */
    private static boolean isIndexCondition(final Expression condition) {
        if ((condition.getDependencies() & Dependency.CONTEXT_POSITION) != 0) {
            return false;
        }
        final Expression inner = condition instanceof final InternalFunctionCall wrapper ? wrapper.getFunction() : condition;
        return inner instanceof GeneralComparison
                || (inner instanceof final Function function && inner instanceof Optimizable
                        && function.getSignature().getReturnType().getPrimaryType() == Type.BOOLEAN);
    }

    /** A copy of the step, without its predicate, with the condition as its only predicate. */
    private static PathExpr branch(final LocationStep step, final Expression condition) {
        final XQueryContext context = step.getContext();
        final LocationStep copy = new LocationStep(context, step.getAxis(), step.getTest());
        copy.setAbbreviated(step.isAbbreviated());
        final Predicate predicate = new Predicate(context);
        predicate.add(condition);
        copy.addPredicate(predicate);
        final PathExpr branch = new PathExpr(context);
        branch.add(copy);
        return branch;
    }

    /** An expression without the paths of one expression that the parser puts around it. */
    private static Expression singleStep(final Expression expression) {
        Expression current = ExpressionUnwrap.unwrapOperand(expression);
        while (current != null && current.getClass() == PathExpr.class && ((PathExpr) current).getLength() == 1) {
            current = ExpressionUnwrap.unwrapOperand(((PathExpr) current).getExpression(0));
        }
        return current;
    }
}
