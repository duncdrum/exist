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
package org.exist.xquery.modules.range;

import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.DefaultExpressionVisitor;
import org.exist.xquery.Expression;
import org.exist.xquery.LocationStep;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.util.ExpressionDumper;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The range index rewrite is kept inside every expression that can hold a step with a predicate. A lone predicated
 * step, and a path, are put under each container; after the query is compiled a step the optimizer rewrote has
 * {@code range:eq} for its comparison. A step no visitor reaches, and a step whose parent cannot replace it, both keep
 * the comparison as written, and the query is silently slower.
 *
 * <p>Not covered, on purpose: a filter expression, {@code (step)[1]}, and a {@code where} clause, whose classes cannot
 * replace what they hold (switching that on for a filter expression turns on the nested-filter optimization, which has
 * its own plan); the body of an inline function, and the arguments of a dynamic function call, which are analyzed and
 * optimized when the function item is called ({@code FunctionReference.analyze}), not when the query is compiled.</p>
 */
class RewriteInContainersTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String STEP = "item[. = 'hit']";

    static Stream<Arguments> forms() {
        return Stream.of(
                arguments("simple map", STEP + " ! string(@n)"),
                arguments("try", "try { " + STEP + " } catch * { () }"),
                arguments("if, then", "if (true()) then " + STEP + " else ()"),
                arguments("if, test", "if (" + STEP + ") then 1 else 2"),
                arguments("let", "let $x := " + STEP + " return $x"),
                arguments("for", "for $x in " + STEP + " return $x"),
                arguments("treat as", "(" + STEP + ") treat as element()*"),
                arguments("instance of", "(" + STEP + ") instance of element()*"),
                arguments("castable as", "(" + STEP + " castable as xs:string)"),
                arguments("cast as", "(" + STEP + " cast as xs:string?)"),
                arguments("arrow, named", "(" + STEP + ") => count()"),
                arguments("arrow, argument", "'x' => string-join(" + STEP + " ! string(@n))"),
                arguments("map value", "map { 'k': " + STEP + " }"),
                arguments("array, square", "[ " + STEP + " ]"),
                arguments("array, curly", "array { " + STEP + " }"),
                arguments("lookup, base", "(" + STEP + ")?x"),
                arguments("lookup, key", "[1]?(count(" + STEP + "))"),
                arguments("function argument", "count(" + STEP + ")"),
                arguments("function argument, user function", "local:f(" + STEP + ")"),
                arguments("not()", "not(" + STEP + ")"),
                arguments("and", "(" + STEP + " and true())"),
                arguments("or", "(" + STEP + " or false())"),
                arguments("general comparison, left", "(" + STEP + " = 'x')"),
                arguments("value comparison", "(" + STEP + " eq 'x')"),
                arguments("arithmetic", "(count(" + STEP + ") + 1)"),
                arguments("string concat", "(" + STEP + " || 'x')"),
                arguments("range", "(1 to count(" + STEP + "))"),
                arguments("unary minus", "(-count(" + STEP + "))"),
                arguments("sequence", "(" + STEP + ", 1)"),
                arguments("union", "(" + STEP + " | " + STEP + ")"),
                arguments("typeswitch operand", "typeswitch (" + STEP + ") case xs:integer return 1 default return 2"),
                arguments("switch operand", "switch (" + STEP + ") case 1 return 1 default return 2"),
                arguments("switch case value", "switch (1) case (" + STEP + " ! 1) return 1 default return 2"),
                arguments("some, input", "some $x in " + STEP + " satisfies true()"),
                arguments("some, satisfies", "some $x in (1) satisfies " + STEP),
                arguments("order by", "for $x in (1) order by count(" + STEP + ") return $x"),
                arguments("element constructor", "<a>{" + STEP + "}</a>"),
                arguments("computed element", "element a { " + STEP + " }"),
                arguments("attribute value", "<a b=\"{" + STEP + "}\"/>"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void aLoneStepKeepsTheRewrite(final String name, final String form) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final List<String> steps = new ArrayList<>();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final Expression compiled = (Expression) pool.getXQueryService().compile(
                    new XQueryContext(broker.getBrokerPool()),
                    "xquery version '3.1'; declare function local:f($x) { $x }; "
                            + "collection('/db/none')/wrap ! ( " + form + " )");
            compiled.accept(new DefaultExpressionVisitor() {
                @Override
                public void visitLocationStep(final LocationStep step) {
                    if (step.getPredicates() != null
                            && step.getPredicates().length > 0
                            && step.getTest().getName() != null
                            && "item".equals(step.getTest().getName().getLocalPart())) {
                        steps.add(ExpressionDumper.dump(step));
                    }
                    super.visitLocationStep(step);
                }
            });
        }
        assertFalse(steps.isEmpty(), name + ": no visitor reaches the step");
        assertTrue(steps.stream().anyMatch(dump -> dump.contains("range:eq")),
                name + ": the step keeps its comparison as written: " + steps);
    }
}
