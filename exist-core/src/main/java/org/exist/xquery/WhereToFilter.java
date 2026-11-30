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
 * Rewrites {@code for $i in S where P($i) return R} to {@code for $i in S[P(.)] return R} when that gives the same
 * items: a condition becomes a predicate of the last step of the source, where the index rewriters turn its
 * comparisons into lookups as they do for any predicate. Without it the condition is evaluated over the whole input of
 * the {@code for} (see {@link WhereClause#preEval(Sequence)}), where nothing offers it to an index.
 *
 * <p>The {@code where} must follow the {@code for} directly; the {@code for} has no positional variable, no
 * {@code allowing empty} and no declared type; the source is a path that ends in a location step. The condition is
 * split at {@code and}, and each conjunct is moved on its own if it is boolean (a number would be a position in a
 * predicate), does not read the focus (which would be the item of the predicate), and names the variable only as the
 * start of a path that is evaluated in the focus of the condition itself: not in a step after the first, a predicate
 * or a nested expression. The path loses its first step, the variable, which leaves the relative path of the
 * predicate. The conjuncts that are not moved stay in the {@code where}, which then runs over the items that remain;
 * a condition of which none can be moved is left as it is.</p>
 *
 * <p>Which expressions evaluate their operands in the focus of their own is listed in {@link #scan}, and an
 * expression that is not listed is not moved: the lasting shape is the free-variable and focus properties of the
 * expression kinds, which replace this list.</p>
 */
final class WhereToFilter {

    private WhereToFilter() {
        // static helpers only
    }

    /**
     * Moves what can be moved of the {@code where} clause that follows a {@code for} into predicates of its source.
     *
     * @param forExpr the {@code for} clause
     * @return true if a conjunct of the {@code where} clause was moved
     */
    static boolean rewrite(final ForExpr forExpr) {
        if (!hasMovableShape(forExpr)) {
            return false;
        }
        final WhereClause where = (WhereClause) forExpr.getReturnExpression();
        if (!(((PathExpr) forExpr.getInputSequence()).getLastExpression() instanceof final LocationStep lastStep)) {
            return false;
        }
        final Split split = split(where.getWhereExpr(), forExpr.getVariable());
        if (split.movable().isEmpty()) {
            return false;
        }
        for (final PathExpr path : split.paths()) {
            path.remove(path.getExpression(0));
        }
        for (final Expression conjunct : split.movable()) {
            final Predicate predicate = new Predicate(forExpr.getContext());
            predicate.add(unwrap(conjunct));
            lastStep.addPredicate(predicate);
        }
        if (split.residual().isEmpty()) {
            removeWhere(forExpr, where);
        } else {
            where.whereExpr = conjunction(split.residual(), forExpr.getContext());
        }
        return true;
    }

    /**
     * The conjuncts of a condition that move into predicates and those that stay, and the paths of the moving ones that
     * start with the variable.
     */
    private record Split(List<Expression> movable, List<Expression> residual, List<PathExpr> paths) {
    }

    private static Split split(final Expression condition, final QName variable) {
        final List<Expression> conjuncts = new ArrayList<>();
        splitConjuncts(condition, conjuncts);
        final Split split = new Split(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (final Expression conjunct : conjuncts) {
            if (isMovable(conjunct, variable, split.paths())) {
                split.movable().add(conjunct);
            } else {
                split.residual().add(conjunct);
            }
        }
        return split;
    }

    /** Takes the {@code where} clause out of the chain of clauses of the {@code for}. */
    private static void removeWhere(final ForExpr forExpr, final WhereClause where) {
        final Expression next = where.getReturnExpression();
        forExpr.setReturnExpression(next);
        if (next instanceof final FLWORClause clause) {
            clause.setPreviousClause(forExpr);
        }
    }

    /** Whether the clause after the {@code for} is a {@code where} and the {@code for} is of the plain kind. */
    private static boolean hasMovableShape(final ForExpr forExpr) {
        return forExpr.getReturnExpression() instanceof WhereClause
                && forExpr.getPositionalVariable() == null
                && !forExpr.allowsEmpty()
                && forExpr.getSequenceType() == null
                && forExpr.getInputSequence().getClass() == PathExpr.class;
    }

    /**
     * Whether a conjunct gives the same items as a predicate, see the class comment. The paths it starts with the
     * variable are added to {@code paths} if it does, and the conjunct must name the variable: one that does not has
     * nothing to gain from being a predicate.
     */
    private static boolean isMovable(final Expression conjunct, final QName variable, final List<PathExpr> paths) {
        final List<PathExpr> own = new ArrayList<>();
        if (conjunct.returnsType() != Type.BOOLEAN
                || Dependency.dependsOn(conjunct, Dependency.CONTEXT_FOCUS)
                || !scan(conjunct, variable, own)
                || own.isEmpty()) {
            return false;
        }
        paths.addAll(own);
        return true;
    }

    /**
     * Collects the paths of an expression that start with the variable, evaluated in the focus of the expression, and
     * fails when the variable is anywhere else. The expression kinds that evaluate their operands in the focus of
     * their own are listed here; the variable may be in any of their operands. Everything else may not mention the
     * variable at all ({@link #withoutVariable}), and an expression of a kind that is not known to be free of it is
     * refused.
     */
    private static boolean scan(final Expression expr, final QName variable, final List<PathExpr> paths) {
        if (expr instanceof final BinaryOp binary) {
            // comparisons, and, or, arithmetic: both operands are evaluated in the focus of the operation
            return scan(binary.getLeft(), variable, paths) && scan(binary.getRight(), variable, paths);
        } else if (expr instanceof final Function function && !(expr instanceof UserDefinedFunction)) {
            // the arguments of a function call, whatever the function
            for (int i = 0; i < function.getArgumentCount(); i++) {
                if (!scan(function.getArgument(i), variable, paths)) {
                    return false;
                }
            }
            return true;
        } else if (expr instanceof final DebuggableExpression debuggable) {
            return scan(debuggable.getFirst(), variable, paths);
        } else if (expr instanceof final ExtensionExpression extension) {
            return scan(extension.getExpression(), variable, paths);
        } else if (expr instanceof final Atomize atomize) {
            return scan(atomize.getExpression(), variable, paths);
        } else if (expr instanceof final DynamicCardinalityCheck check) {
            return scan(check.getExpression(), variable, paths);
        } else if (expr instanceof DynamicTypeCheck || expr instanceof UntypedValueCheck) {
            return scan(expr.getSubExpression(0), variable, paths);
        } else if (expr.getClass() == PathExpr.class) {
            return scanPath((PathExpr) expr, variable, paths);
        }
        return withoutVariable(expr, variable);
    }

    /** A path: its first step is evaluated in the focus of the path, each step after it in a focus of its own. */
    private static boolean scanPath(final PathExpr path, final QName variable, final List<PathExpr> paths) {
        if (path.getLength() == 0) {
            return true;
        }
        final Expression first = path.getExpression(0);
        for (int i = 1; i < path.getLength(); i++) {
            if (!withoutVariable(path.getExpression(i), variable)) {
                return false;
            }
        }
        if (startsWith(first, variable)) {
            // the variable alone is not a path to make relative
            if (path.getLength() == 1) {
                return false;
            }
            paths.add(path);
            return true;
        }
        // a path of one expression, such as an operand of `and`, holds the expression
        return path.getLength() == 1 ? scan(first, variable, paths) : withoutVariable(first, variable);
    }

    /**
     * Whether an expression does not mention the variable. Only the kinds of expression that are known to list all of
     * their operands answer true; for any other kind the answer is false, so that the variable is never overlooked.
     */
    private static boolean withoutVariable(final Expression expr, final QName variable) {
        if (expr instanceof final VariableReference ref) {
            return !ref.getName().equals(variable);
        } else if (expr instanceof LiteralValue || expr instanceof ContextItemExpression) {
            return true;
        } else if (expr instanceof final LocationStep step) {
            return allWithoutVariable(step.getPredicates(), variable);
        } else if (expr instanceof final FilteredExpression filtered) {
            return withoutVariable(filtered.getExpression(), variable)
                    && allWithoutVariable(filtered.getPredicates().toArray(new Predicate[0]), variable);
        } else if (expr instanceof final PathExpr path
                && (expr.getClass() == PathExpr.class || expr instanceof BinaryOp || expr instanceof Function
                        || expr instanceof Predicate)) {
            for (int i = 0; i < path.getSubExpressionCount(); i++) {
                if (!withoutVariable(path.getSubExpression(i), variable)) {
                    return false;
                }
            }
            return true;
        } else if (expr instanceof final DebuggableExpression debuggable) {
            return withoutVariable(debuggable.getFirst(), variable);
        } else if (expr instanceof final Operands operands) {
            final boolean[] free = {true};
            operands.forEachOperand(operand -> free[0] = free[0] && withoutVariable(operand, variable));
            return free[0];
        }
        return false;
    }

    private static boolean allWithoutVariable(final Expression @Nullable [] expressions, final QName variable) {
        if (expressions != null) {
            for (final Expression expression : expressions) {
                if (!withoutVariable(expression, variable)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The operands of {@code and}, at any depth, seen through the wrappers the parser puts around them. */
    private static void splitConjuncts(final Expression expr, final List<Expression> conjuncts) {
        final Expression inner = unwrap(expr);
        if (inner instanceof final OpAnd and) {
            splitConjuncts(and.getLeft(), conjuncts);
            splitConjuncts(and.getRight(), conjuncts);
        } else {
            conjuncts.add(expr);
        }
    }

    /** The conjuncts that stay in the {@code where} clause, as one condition. */
    private static Expression conjunction(final List<Expression> conjuncts, final XQueryContext context) {
        Expression result = conjuncts.getFirst();
        for (int i = 1; i < conjuncts.size(); i++) {
            final OpAnd and = new OpAnd(context);
            and.add(result);
            and.add(conjuncts.get(i));
            result = and;
        }
        return result;
    }

    /** The index rewriters expect the comparison itself as the expression of a predicate, not a wrapper around it. */
    private static Expression unwrap(final Expression expr) {
        Expression current = expr;
        while (true) {
            if (current instanceof final DebuggableExpression debuggable) {
                current = debuggable.getFirst();
            } else if (current.getClass() == PathExpr.class && ((PathExpr) current).getLength() == 1) {
                current = ((PathExpr) current).getExpression(0);
            } else {
                return current;
            }
        }
    }

    private static boolean startsWith(final @Nullable Expression expr, final QName variable) {
        return expr instanceof final VariableReference ref && ref.getName().equals(variable);
    }
}
