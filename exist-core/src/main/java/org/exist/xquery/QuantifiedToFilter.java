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

import org.exist.dom.QName;
import org.exist.xquery.value.Type;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Rewrites {@code [some $s in PATH satisfies f($s, ...)]} to {@code [PATH[f(., ...)]]} when that gives the same items:
 * the call becomes a predicate of the last step of the path, where the index rewriters turn it into a lookup as they do
 * for any predicate. The quantified spelling is the one that conforms for a function that takes a single item (a
 * sequence of more than one is a type error, #6745), and without the rewrite it is evaluated item by item, which is the
 * work an index exists to avoid.
 *
 * <p>The predicate has to be the quantified expression alone, and it has to be {@code some}: {@code every} needs the
 * items that do not match. The path has to end in a location step, so that its items are nodes and its value in the
 * predicate is a truth value, not a position. The call has to be a {@link BoundSequenceOptimizable}, which is boolean,
 * and take the variable as its first argument; its other arguments have to be literals or variables other than the one
 * bound, so that they have the same value in the focus of an item of the path as in the focus of the predicate. The
 * last step of the path has no predicate of its own, which could be a position that the call would have to follow, and
 * it is not a wildcard, which gives an index no name to look up. The allowlist is on purpose: an expression of a kind
 * that the visitors do not enter could read the variable or the focus unseen.</p>
 *
 * <p>The items are the same, and so are the errors for a value of the wrong type. What can differ is the evaluation
 * order: {@code some} stops at the first item that matches, and the predicate looks at all of them, so a later item
 * that raises an error raises it in the rewritten query only.</p>
 *
 * <p>The shapes that are moved are listed, and a shape that is not listed is left as written. The rewrite takes the
 * place of {@code Optimizer.FindOptimizable#visitQuantifiedMatch}, which only the legacy index serves.</p>
 */
final class QuantifiedToFilter {

    private QuantifiedToFilter() {
        // static helpers only
    }

    /**
     * Moves the call of a quantified match in a predicate into a predicate of the path it quantifies over.
     *
     * @param predicate the predicate
     * @return true if the predicate was rewritten, and the expression has to be analyzed again
     */
    static boolean rewrite(final Predicate predicate) {
        final QuantifiedExpression quantified = quantifiedMatchIn(predicate);
        if (quantified == null) {
            return false;
        }
        final PathExpr path = pathOf(quantified.getInputSequence());
        if (path == null || !(path.getLastExpression() instanceof final LocationStep lastStep)
                || lastStep.getTest().isWildcardTest() || hasPredicates(lastStep)) {
            // a predicate of the step that comes first may be a position, which the call must not move before
            return false;
        }
        // the call as the parser wrote it, in the wrapper the index rewriters look for
        final Expression condition = singleStep(quantified.getReturnExpression());
        final Function call = boundCall(condition);
        if (call == null) {
            return false;
        }
        final List<Expression> arguments = arguments(call, quantified.getVariable());
        if (arguments == null) {
            return false;
        }
        try {
            call.setArguments(arguments);
        } catch (final XPathException e) {
            return false;
        }
        final Predicate moved = new Predicate(predicate.getContext());
        moved.add(condition);
        lastStep.addPredicate(moved);
        predicate.replaceAllSteps(path);
        return true;
    }

    /** The function of the call if it is one that the index serves and gives a truth value, otherwise null. */
    private static @Nullable Function boundCall(final Expression condition) {
        final Expression inner = ExpressionUnwrap.unwrapOperand(condition);
        final Function call = inner instanceof final Function function ? function : null;
        return call instanceof BoundSequenceOptimizable && call.returnsType() == Type.BOOLEAN ? call : null;
    }

    /** The quantified expression that is the whole of the predicate, if it is a plain {@code some}. */
    private static @Nullable QuantifiedExpression quantifiedMatchIn(final Predicate predicate) {
        if (predicate.getLength() != 1) {
            return null;
        }
        final Expression condition = ExpressionUnwrap.unwrapOperand(predicate.getExpression(0));
        if (condition instanceof final QuantifiedExpression quantified
                && quantified.getType() == FLWORClause.ClauseType.SOME
                && quantified.getSequenceType() == null
                && quantified.getVariable() != null
                && quantified.getInputSequence() != null) {
            return quantified;
        }
        return null;
    }

    private static boolean hasPredicates(final LocationStep step) {
        final Predicate[] predicates = step.getPredicates();
        return predicates != null && predicates.length > 0;
    }

    /** An expression without the paths of one expression that the parser puts around it. */
    private static Expression singleStep(final Expression expression) {
        Expression current = expression;
        while (current.getClass() == PathExpr.class && ((PathExpr) current).getLength() == 1) {
            current = ((PathExpr) current).getExpression(0);
        }
        return current;
    }

    /** The path of the source, which is made one if it is a step alone. */
    private static @Nullable PathExpr pathOf(final Expression source) {
        final Expression inner = ExpressionUnwrap.unwrapOperand(source);
        if (inner instanceof final LocationStep step && !(inner instanceof ContextItemExpression)) {
            final PathExpr path = new PathExpr(step.getContext());
            path.add(step);
            return path;
        }
        return inner != null && inner.getClass() == PathExpr.class ? (PathExpr) inner : null;
    }

    /**
     * The arguments of the call with the context item for the variable, as the parser wrote them: the checks the
     * analysis put around an argument are put again when the expression is analyzed again. Null if the first argument
     * is not the variable or another is not a literal or a variable.
     */
    private static @Nullable List<Expression> arguments(final Function call, final QName variable) {
        final int count = call.getArgumentCount();
        if (count < 2 || count > 3 || !isVariable(strip(call.getArgument(0)), variable)) {
            return null;
        }
        final List<Expression> arguments = new ArrayList<>(count);
        arguments.add(new ContextItemExpression(call.getContext()));
        for (int i = 1; i < count; i++) {
            final Expression argument = strip(call.getArgument(i));
            final boolean independent = argument instanceof LiteralValue
                    || (argument instanceof final VariableReference ref && !ref.getName().equals(variable));
            if (!independent) {
                return null;
            }
            arguments.add(argument);
        }
        return arguments;
    }

    private static boolean isVariable(@Nullable final Expression expression, final QName variable) {
        return expression instanceof final VariableReference ref && ref.getName().equals(variable);
    }

    /** An argument without the wrappers of the parser and the checks of the analysis. */
    private static @Nullable Expression strip(final Expression argument) {
        Expression current = ExpressionUnwrap.unwrapOperand(argument);
        while (current instanceof DynamicCardinalityCheck || current instanceof DynamicTypeCheck
                || current instanceof Atomize || current instanceof UntypedValueCheck) {
            current = ExpressionUnwrap.unwrapOperand(current.getSubExpression(0));
        }
        return current;
    }
}
