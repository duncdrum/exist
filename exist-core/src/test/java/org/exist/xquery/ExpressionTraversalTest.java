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

import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.util.ExpressionDumper;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which expressions a visitor reaches below an expression that holds other expressions, and in what order. A visitor
 * such as the optimizer or the variable inliner only ever sees the parts of a query that every expression on the way
 * down passes on; one that does not pass its operands on hides them, and a predicate inside is never rewritten.
 *
 * <p>Each form has one comparison per operand, each with its own constant, so the list of constants a visitor meets is
 * the order of the traversal.</p>
 */
class ExpressionTraversalTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final Pattern CONSTANT = Pattern.compile("k\\d");

    static Stream<Arguments> forms() {
        return Stream.of(
                arguments("union", "(collection('/db/none')//a[. = 'k1'] | collection('/db/none')//b[. = 'k2'])", List.of("k1", "k2")),
                arguments("intersect", "(collection('/db/none')//a[. = 'k1'] intersect collection('/db/none')//b[. = 'k2'])", List.of("k1", "k2")),
                arguments("except", "(collection('/db/none')//a[. = 'k1'] except collection('/db/none')//b[. = 'k2'])", List.of("k1", "k2")),
                arguments("square array", "[ collection('/db/none')//a[. = 'k1'], collection('/db/none')//b[. = 'k2'] ]", List.of("k1", "k2")),
                arguments("curly array", "array { collection('/db/none')//a[. = 'k1'], collection('/db/none')//b[. = 'k2'] }", List.of("k1", "k2")),
                arguments("map", "map { 'x': collection('/db/none')//a[. = 'k1'], 'y': collection('/db/none')//b[. = 'k2'] }", List.of("k1", "k2")),
                arguments("typeswitch", "typeswitch (collection('/db/none')//c[. = 'k0']) case xs:integer return collection('/db/none')//a[. = 'k1'] default return collection('/db/none')//b[. = 'k2']", List.of("k0", "k1", "k2")),
                arguments("switch", "switch (collection('/db/none')//c[. = 'k0']) case 1 return collection('/db/none')//a[. = 'k1'] default return collection('/db/none')//b[. = 'k2']", List.of("k0", "k1", "k2")),
                arguments("treat as", "(collection('/db/none')//a[. = 'k1']) treat as element()*", List.of("k1")),
                arguments("instance of", "(collection('/db/none')//a[. = 'k1']) instance of element()*", List.of("k1")),
                arguments("arrow", "(collection('/db/none')//a[. = 'k1']) => count()", List.of("k1")),
                arguments("arrow with an argument", "(collection('/db/none')//a[. = 'k1']) => subsequence(count(collection('/db/none')//b[. = 'k2']) + 1)", List.of("k1", "k2")),
                arguments("some", "some $x in collection('/db/none')//a[. = 'k1'] satisfies collection('/db/none')//b[. = 'k2']", List.of("k1", "k2")),
                arguments("every", "every $x in collection('/db/none')//a[. = 'k1'] satisfies collection('/db/none')//b[. = 'k2']", List.of("k1", "k2")),
                arguments("lookup", "map { 'a': collection('/db/none')//a[. = 'k1'] }?a", List.of("k1")),
                arguments("lookup with a key expression", "[ collection('/db/none')//a[. = 'k1'] ]?(count(collection('/db/none')//b[. = 'k2']) + 1)", List.of("k1", "k2")),
                arguments("switch case value", "switch (collection('/db/none')//c[. = 'k0']) case (collection('/db/none')//a[. = 'k1'] ! 1) return 1 default return collection('/db/none')//b[. = 'k2']", List.of("k0", "k1", "k2")),
                arguments("castable as", "(collection('/db/none')//a[. = 'k1'] castable as xs:string)", List.of("k1")),
                arguments("range", "(count(collection('/db/none')//a[. = 'k1']) to count(collection('/db/none')//b[. = 'k2']))", List.of("k1", "k2")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void aVisitorReachesTheOperandsInOrder(final String name, final String form, final List<String> expected)
            throws Exception {
        assertEquals(expected, constantsInVisitOrder(form));
    }

    private static List<String> constantsInVisitOrder(final String form) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final Expression compiled = (Expression) pool.getXQueryService()
                    .compile(new XQueryContext(broker.getBrokerPool()), "xquery version '3.1'; " + form);
            final List<String> constants = new ArrayList<>();
            compiled.accept(new DefaultExpressionVisitor() {
                @Override
                public void visitGeneralComparison(final GeneralComparison comparison) {
                    final Matcher matcher = CONSTANT.matcher(ExpressionDumper.dump(comparison.getRight()));
                    if (matcher.find()) {
                        constants.add(matcher.group());
                    }
                    super.visitGeneralComparison(comparison);
                }
            });
            return constants;
        }
    }
}
