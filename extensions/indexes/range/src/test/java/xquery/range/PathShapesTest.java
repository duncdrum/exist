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
package xquery.range;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.exist.test.pathshapes.PathShapes;
import org.exist.test.pathshapes.PathShapes.Matrix;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Range comparisons and functions over the shapes a path can have, with the range index and with no index: the matrices {@code path-shapes.xqm} and {@code path-shapes-noindex.xqm} are generated from, see {@link PathShapes}.
 */
class PathShapesTest {

    /** The answers of a predicate that holds where a child {@code t} is "hit". */
    private static final String ARGUMENT_HITS = """
            desc               1 2 3 #3
            child              1 2 3 #3
            desc-after-child   1 2 3 #3
            self               1 2 3 #3
            wildcard           1 2 3 o1 o2 o3 #6
            wildcard-desc      1 2 3 o1 o2 o3 #6
            union              1 2 3 o1 o2 o3 #6
            variable           1 2 3 #3
            two-filters        2 3 #2
            typed-argument     1 2 3 #3
            parent             1 2 3 #3
            following-sibling  o1 o2 o3 #3
            nested-child       #0
            nested-desc        c1 c2 c3 #3
            pred-before        2 3 #2
            narrowed           3 #1
            for                1 2 #2
            doc-filter         #0
            """;

    /** The answers of a predicate that holds where the node contains "hit". */
    private static final String MATCHES_HITS = """
            desc                    1 2 3 #3
            child                   1 2 3 #3
            desc-after-child        1 2 3 #3
            after-wildcard          1 2 3 #3
            element-test            1 2 3 #3
            dos                     1 2 3 #3
            self                    1 2 3 #3
            wildcard                1 2 3 o1 o2 o3 #6
            wildcard-desc           1 2 3 o1 o2 o3 #15
            node                    1 2 3 o1 o2 o3 #6
            node-desc               1 2 3 o1 o2 o3 #21
            element                 1 2 3 o1 o2 o3 #6
            other-child             o1 o2 o3 #3
            other-desc              o1 o2 o3 #3
            ns-child                1 2 3 #3
            ns-wildcard             1 2 3 #3
            any-ns                  1 2 3 #3
            union                   1 2 3 o1 o2 o3 #6
            paren-step              1 2 3 #3
            paren-path              1 2 3 #3
            variable                1 2 3 #3
            two-filters             2 3 #2
            typed-argument          1 2 3 #3
            typed-variable          1 2 3 #3
            parent                  1 2 3 #3
            ancestor                1 2 3 #3
            following-sibling       o1 o2 o3 #3
            preceding-sibling       1 2 3 #3
            nested-child            t1 t2 t3 #3
            nested-desc             c1 c2 c3 t1 t2 t3 #6
            nested-any              c1 c2 c3 t1 t2 t3 #6
            nested-first            t1 t2 t3 #3
            pred-before             2 3 #2
            pred-after              2 3 #2
            narrowed                3 #1
            in-predicate            1 2 3 #3
            for                     1 2 #2
            pos-first               #0
            pos-second              1 2 3 #3
            pos-after               1 2 3 #3
            doc-filter              #3
            doc-variable            #3
            doc-self                #3
            doc-one                 #1
            doc-root                #3
            doc-root-step           #3
            from-doc-variable       1 2 3 #3
            desc-from-doc-variable  1 2 3 #3
            text                    #3
            text-desc               #6
            comment                 #0
            comment-desc            #0
            pi                      #0
            attribute-no-index      #0
            attribute               1 2 3 #3
            attribute-desc          1 2 3 #3
            attribute-wildcard      1 2 3 #3
            attribute-vector        #0
            attribute-vector-desc   #0
            unindexed               u1 u2 u3 #3
            """;

    /** The answers of a predicate that holds where a descendant {@code t} is "hit". */
    private static final String DESCENDANT_HITS = """
            desc               1 2 3 #3
            child              1 2 3 #3
            desc-after-child   1 2 3 #3
            self               1 2 3 #3
            wildcard           1 2 3 o1 o2 o3 #6
            wildcard-desc      1 2 3 o1 o2 o3 #9
            union              1 2 3 o1 o2 o3 #6
            variable           1 2 3 #3
            two-filters        2 3 #2
            typed-argument     1 2 3 #3
            parent             1 2 3 #3
            following-sibling  o1 o2 o3 #3
            nested-child       t1 t2 t3 #3
            nested-desc        c1 c2 c3 t1 t2 t3 #6
            pred-before        2 3 #2
            narrowed           3 #1
            for                1 2 #2
            doc-filter         #3
            """;

    /** The answers of a predicate that holds where a child {@code t} is "hit", and for item 5. */
    private static final String ARGUMENT_HITS_AND_FIVE = """
            desc               1 2 3 5 #4
            child              1 2 3 5 #4
            desc-after-child   1 2 3 5 #4
            self               1 2 3 5 #4
            wildcard           1 2 3 5 o1 o2 o3 #7
            wildcard-desc      1 2 3 5 o1 o2 o3 #7
            union              1 2 3 5 o1 o2 o3 #7
            variable           1 2 3 5 #4
            two-filters        2 3 5 #3
            typed-argument     1 2 3 5 #4
            parent             1 2 3 5 #4
            following-sibling  o1 o2 o3 #3
            nested-child       #0
            nested-desc        c1 c2 c3 #3
            pred-before        2 3 5 #3
            narrowed           3 5 #2
            for                1 2 #2
            doc-filter         #0
            """;

    /** The answers of a predicate that holds where no child {@code t} is "hit". */
    private static final String ARGUMENT_MISSES = """
            desc               10 4 5 6 7 8 9 #7
            child              10 4 5 6 7 8 9 #7
            desc-after-child   10 4 5 6 7 8 9 #7
            self               10 4 5 6 7 8 9 #7
            wildcard           10 4 5 6 7 8 9 o10 o4 o5 o6 o7 o8 o9 #14
            wildcard-desc      10 4 5 6 7 8 9 o10 o4 o5 o6 o7 o8 o9 #44
            union              10 4 5 6 7 8 9 o10 o4 o5 o6 o7 o8 o9 #14
            variable           10 4 5 6 7 8 9 #7
            two-filters        10 4 5 6 7 8 9 #7
            typed-argument     10 4 5 6 7 8 9 #7
            parent             10 4 5 6 7 8 9 #7
            following-sibling  o10 o4 o5 o6 o7 o8 o9 #7
            nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
            nested-desc        c10 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #17
            pred-before        10 4 5 6 7 8 9 #7
            narrowed           10 4 5 6 7 8 9 #7
            for                #0
            doc-filter         #10
            """;

    /** The answers of a where clause that holds where a child {@code t} of the item is "hit". */
    private static final String WHERE_HITS = """
            desc               1 2 3 #3
            child              1 2 3 #3
            wildcard           1 2 3 o1 o2 o3 #6
            union              1 2 3 o1 o2 o3 #6
            paren-path         1 2 3 #3
            variable           1 2 3 #3
            from-variable      1 2 3 #3
            parent             1 2 3 #3
            following-sibling  o1 o2 o3 #3
            pred-before        2 3 #2
            pos-first          #0
            pos-second         1 2 3 #3
            pos-last           1 2 3 #3
            nested-child       #0
            nested-desc        c1 c2 c3 #3
            nested-any         c1 c2 c3 #3
            nested-first       #0
            nested-first-any   c1 c2 c3 #3
            for-before         1 2 3 #3
            let-between        1 2 3 #3
            let-after          1 2 3 #3
            order-by           1 2 3 #3
            two-wheres         2 3 #2
            same-variable      o1 o2 o3 #3
            in-predicate       1 2 3 #3
            position           1 2 3 #3
            declared-type      1 2 3 #3
            allowing-empty     1 2 3 #3
            """;

    /** The answers of a predicate that holds nowhere. */
    private static final String ARGUMENT_NONE = """
            desc               #0
            child              #0
            desc-after-child   #0
            self               #0
            wildcard           #0
            wildcard-desc      #0
            union              #0
            variable           #0
            two-filters        #0
            typed-argument     #0
            parent             #0
            following-sibling  #0
            nested-child       #0
            nested-desc        #0
            pred-before        #0
            narrowed           #0
            for                #0
            doc-filter         #0
            """;

    /** The answers of a predicate that holds everywhere. */
    private static final String ARGUMENT_ALL = """
            desc               1 10 2 3 4 5 6 7 8 9 #10
            child              1 10 2 3 4 5 6 7 8 9 #10
            desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
            self               1 10 2 3 4 5 6 7 8 9 #10
            wildcard           1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #20
            wildcard-desc      1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #50
            union              1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #20
            variable           1 10 2 3 4 5 6 7 8 9 #10
            two-filters        10 2 3 4 5 6 7 8 9 #9
            typed-argument     1 10 2 3 4 5 6 7 8 9 #10
            parent             1 10 2 3 4 5 6 7 8 9 #10
            following-sibling  o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #10
            nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
            nested-desc        c1 c10 c2 c3 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #20
            pred-before        10 2 3 4 5 6 7 8 9 #9
            narrowed           10 3 4 5 6 7 8 9 #8
            for                1 2 #2
            doc-filter         #10
            """;

    @Test
    void rangeIsGenerated() throws IOException {
        final Path file = Path.of("src/test/xquery/range/path-shapes.xqm");
        final Matrix matrix = range();
        PathShapes.writeIfRequested(matrix, file);
        assertEquals(matrix.render(), Files.readString(file, StandardCharsets.UTF_8), PathShapes.notGenerated(file));
    }

    @Test
    void noIndexIsGenerated() throws IOException {
        final Path file = Path.of("src/test/xquery/range/path-shapes-noindex.xqm");
        final Matrix matrix = noIndex();
        PathShapes.writeIfRequested(matrix, file);
        assertEquals(matrix.render(), Files.readString(file, StandardCharsets.UTF_8), PathShapes.notGenerated(file));
    }

    static Matrix range() {
        final Matrix matrix = new Matrix("range")
                .imports("import module namespace range=\"http://exist-db.org/xquery/range\";")
                .index("<range><create qname=\"item\" type=\"xs:string\"/><create qname=\"sec\" type=\"xs:string\"/><create qname=\"part\" type=\"xs:string\"/><create qname=\"h:body\" type=\"xs:string\"/><create qname=\"t\" type=\"xs:string\"/><create qname=\"@a\" type=\"xs:string\"/><create qname=\"other\"><field name=\"ps-range\" match=\"t\" type=\"xs:string\"/></create><create qname=\"longci\" type=\"xs:string\" case=\"no\"/><create qname=\"longcoll\" type=\"xs:string\" collation=\"http://www.w3.org/2013/collation/UCA?lang=de\"/><create qname=\"longonly\" type=\"xs:string\"/><create qname=\"longpair\"><field name=\"ps-long-a\" match=\"a\" type=\"xs:string\"/><field name=\"ps-long-b\" match=\"b\" type=\"xs:string\"/></create></range>")
                .withStateCollections("<range><create qname=\"t\" type=\"xs:string\"/></range>")
                .withLongTexts();

        matrix.section("A range comparison", "eq", ". = \"hit\"", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #12
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #18
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            #0
                nested-desc             c1 c2 c3 #3
                nested-any              c1 c2 c3 #3
                nested-first            #0
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                pos-first               #0
                pos-second              1 2 3 #3
                pos-after               1 2 3 #3
                doc-filter              #0
                doc-variable            #0
                doc-self                #0
                doc-one                 #0
                doc-root                #0
                doc-root-step           #0
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """)
                .note("unindexed", "A comparison is not an index function: a node that no configuration indexes is scanned and found, as XPath says");
        matrix.section("fn:matches", "matches", "matches(., \"hit\")", PathShapes.STEP, MATCHES_HITS)
                .note("unindexed", "fn:matches is not an index function: a node that no configuration indexes is scanned and found, as XPath says");
        matrix.section("A range comparison on a child", "eq-child", "t = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A range comparison on an attribute", "eq-attribute", "@a = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:matches on a child", "matches-child", "matches(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:contains on a child", "contains-child", "contains(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on an attribute", "key-by-item-attribute", "@a = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 #5
                wildcard-desc      10 2 4 6 8 #5
                union              10 2 4 6 8 #5
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on a child", "key-by-item-child", "t = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                wildcard-desc      10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                union              10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  o10 o4 o5 o6 o7 o8 o9 #7
                nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
                nested-desc        c10 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #17
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that is another path of the item", "key-is-path-of-item", "t = @a", PathShapes.ARGUMENT, """
                desc               1 10 2 3 4 5 6 7 8 9 #10
                child              1 10 2 3 4 5 6 7 8 9 #10
                desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
                self               1 10 2 3 4 5 6 7 8 9 #10
                wildcard           1 10 2 3 4 5 6 7 8 9 #10
                wildcard-desc      1 10 2 3 4 5 6 7 8 9 #10
                union              1 10 2 3 4 5 6 7 8 9 #10
                variable           1 10 2 3 4 5 6 7 8 9 #10
                two-filters        10 2 3 4 5 6 7 8 9 #9
                typed-argument     1 10 2 3 4 5 6 7 8 9 #10
                parent             1 10 2 3 4 5 6 7 8 9 #10
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 3 4 5 6 7 8 9 #9
                narrowed           10 3 4 5 6 7 8 9 #8
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the size of the focus", "key-by-last", "@a = (if (last() = 1) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           10 4 5 6 7 8 9 #7
                wildcard-desc      10 4 5 6 7 8 9 #7
                union              10 4 5 6 7 8 9 #7
                variable           10 4 5 6 7 8 9 #7
                two-filters        10 4 5 6 7 8 9 #7
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.partialSection("range:eq", "range-eq", "range:eq(., \"hit\")", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #9
                node               1 2 3 #3
                other-child        #0
                other-desc         #0
                ns-child           1 2 3 #3
                ns-wildcard        1 2 3 #3
                any-ns             1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("ns-wildcard", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990")
                .pending("any-ns", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990");
        matrix.section("range:eq on a child", "range-eq-child", "range:eq(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.partialSection("range:eq with a key that depends on the item", "range-eq-key-by-item", "range:eq(@a, (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\"))", """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                """);
        matrix.partialSection("range:eq with a key that depends on the size of the focus", "range-eq-key-by-last", "range:eq(@a, (if (last() = 1) then \"hit\" else \"miss\"))", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                narrowed           3 #1
                for                1 2 #2
                """);
        matrix.partialSection("range:matches", "range-matches", "range:matches(., \"hit\")", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #9
                node               1 2 3 #3
                other-child        #0
                other-desc         #0
                ns-child           1 2 3 #3
                ns-wildcard        1 2 3 #3
                any-ns             1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("ns-wildcard", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990")
                .pending("any-ns", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990");
        matrix.partialSection("range:field-eq", "range-field", "range:field-eq(\"ps-range\", \"hit\")", """
                wildcard           o1 o2 o3 #3
                wildcard-desc      o1 o2 o3 #6
                node               o1 o2 o3 #3
                element            o1 o2 o3 #3
                other-child        o1 o2 o3 #3
                other-desc         o1 o2 o3 #3
                union              o1 o2 o3 #3
                variable           #0
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                for                #0
                doc-filter         #3
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("wildcard", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987")
                .pending("wildcard-desc", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987")
                .pending("element", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987");
        matrix.section("After a sequence that was empty: a comparison on an attribute", "after-nothing-eq-attribute", "@a = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a comparison on a child", "after-nothing-eq-child", "t = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:matches on a child", "after-nothing-matches-child", "matches(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:contains on a child", "after-nothing-contains-child", "contains(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a quantified fn:matches", "after-nothing-quantified", "some $s in t satisfies matches($s, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: range:eq on a child", "after-nothing-range-eq-child", "range:eq(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.partialSection("After another collection: a comparison on an attribute", "elsewhere-eq-attribute", "@a = \"hit\"", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 1 2 2 3 3 #6
                bare-then-indexed      1 1 2 2 3 3 #6
                indexed-then-partial   1 1 2 2 3 3 #6
                partial-then-indexed   1 1 2 2 3 3 #6
                """);
        matrix.partialSection("After another collection: fn:matches on an attribute", "elsewhere-matches-attribute", "matches(@a, \"^hit\")", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 1 2 2 3 3 #6
                bare-then-indexed      1 1 2 2 3 3 #6
                indexed-then-partial   1 1 2 2 3 3 #6
                partial-then-indexed   1 1 2 2 3 3 #6
                """);
        matrix.partialSection("After another collection: range:eq on a child, which has no fallback", "elsewhere-range-eq-child", "range:eq(t, \"hit\")", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 2 3 #3
                bare-then-indexed      1 2 3 #3
                """);
        matrix.partialSection("Long texts: a comparison with a short text", "long-eq-short", ". = \"hit\"", PathShapes.LONG, """
                desc        1 3 6 #3
                child       1 3 6 #3
                """);
        // the wildcard, the variable and other have no index to use here: one section shows that they stay right
        matrix.partialSection("Long texts: a comparison with a long text", "long-eq-long", ". = ps:text(2)", PathShapes.LONG, """
                desc        2 #1
                child       2 #1
                wildcard    2 o2 #2
                variable    2 #1
                other-desc  o2 #1
                """);
        matrix.partialSection("Long texts: a text longer in bytes only", "long-eq-bytes", ". = ps:text(7)", PathShapes.LONG, """
                desc        7 #1
                child       7 #1
                """);
        matrix.partialSection("Long texts: the longest text a term holds", "long-eq-limit", ". = ps:text(8)", PathShapes.LONG, """
                desc        8 #1
                child       8 #1
                """);
        matrix.partialSection("Long texts: one byte more", "long-eq-over-limit", ". = ps:text(9)", PathShapes.LONG, """
                desc        9 #1
                child       9 #1
                """);
        matrix.partialSection("Long texts: a short and a long text", "long-eq-many", ". = (\"miss\", ps:text(2))", PathShapes.LONG, """
                desc        2 4 #2
                child       2 4 #2
                """);
        matrix.partialSection("Long texts: not equal to a short text", "long-ne-short", ". != \"hit\"", PathShapes.LONG, """
                desc        2 4 5 7 8 9 #6
                child       2 4 5 7 8 9 #6
                """);
        matrix.partialSection("Long texts: not equal to a long text", "long-ne-long", ". != ps:text(2)", PathShapes.LONG, """
                desc        1 3 4 5 6 7 8 9 #8
                child       1 3 4 5 6 7 8 9 #8
                """);
        matrix.partialSection("Long texts: less than a short text", "long-lt-short", ". < \"miss\"", PathShapes.LONG, """
                desc        1 2 3 5 6 #5
                child       1 2 3 5 6 #5
                """);
        matrix.partialSection("Long texts: less than a long text", "long-lt-long", ". < ps:text(5)", PathShapes.LONG, """
                desc        1 2 3 6 #4
                child       1 2 3 6 #4
                """);
        matrix.partialSection("Long texts: greater than a short text", "long-gt-short", ". > \"hit\"", PathShapes.LONG, """
                desc        2 4 5 7 8 9 #6
                child       2 4 5 7 8 9 #6
                """);
        matrix.partialSection("Long texts: at least a long text", "long-ge-long", ". >= ps:text(5)", PathShapes.LONG, """
                desc        4 5 7 8 9 #5
                child       4 5 7 8 9 #5
                """);
        matrix.partialSection("Long texts: fn:starts-with", "long-starts-with", "starts-with(., \"hit\")", PathShapes.LONG, """
                desc        1 2 3 5 6 #5
                child       1 2 3 5 6 #5
                """);
        matrix.partialSection("Long texts: fn:ends-with", "long-ends-with", "ends-with(., \"x\")", PathShapes.LONG, """
                desc        8 9 #2
                child       8 9 #2
                """);
        matrix.partialSection("Long texts: fn:contains", "long-contains", "contains(., \"x1\")", PathShapes.LONG, """
                desc        2 #1
                child       2 #1
                """);
        matrix.partialSection("Long texts: fn:matches with an anchored pattern", "long-matches", "matches(., \"^hitx+2$\")", PathShapes.LONG, """
                desc        5 #1
                child       5 #1
                """);
        matrix.partialSection("Long texts: fn:starts-with and a long key", "long-starts-with-long", "starts-with(., substring(ps:text(2), 1, 40000))", PathShapes.LONG, """
                desc   2 5 #2
                child  2 5 #2
                """);
        matrix.partialSection("Long texts: fn:ends-with and a long key", "long-ends-with-long", "ends-with(., substring(ps:text(5), 2))", PathShapes.LONG, """
                desc   5 #1
                child  5 #1
                """);
        matrix.partialSection("Long texts: fn:contains and a long key", "long-contains-long", "contains(., substring(ps:text(2), 2))", PathShapes.LONG, """
                desc   2 #1
                child  2 #1
                """);
        matrix.partialSection("Long texts: a child", "long-child-eq-short", "t = \"hit\"", PathShapes.LONG, """
                desc        1 3 6 #3
                wildcard    1 3 6 o1 o3 o6 #6
                other-desc  o1 o3 o6 #3
                """);
        matrix.partialSection("Long texts: a child with a long text", "long-child-eq-long", "t = ps:text(2)", PathShapes.LONG, """
                desc        2 #1
                wildcard    2 o2 #2
                other-desc  o2 #1
                """);
        matrix.partialSection("Long texts: a child unlike a long text", "long-child-ne-long", "t != ps:text(2)", PathShapes.LONG, """
                desc        1 3 4 5 6 7 8 9 #8
                wildcard    1 3 4 5 6 7 8 9 o1 o3 o4 o5 o6 o7 o8 o9 #16
                other-desc  o1 o3 o4 o5 o6 o7 o8 o9 #8
                """);
        matrix.partialSection("Long texts: a child that starts with a text", "long-child-starts-with", "starts-with(t, \"hit\")", PathShapes.LONG, """
                desc        1 2 3 5 6 #5
                wildcard    1 2 3 5 6 o1 o2 o3 o5 o6 #10
                other-desc  o1 o2 o3 o5 o6 #5
                """);
        matrix.partialSection("Long texts: an attribute", "long-attribute-eq-short", "@a = \"hit\"", PathShapes.LONG, """
                desc      1 3 6 #3
                variable  1 3 6 #3
                """);
        matrix.partialSection("Long texts: an attribute with a long text", "long-attribute-eq-long", "@a = ps:text(2)", PathShapes.LONG, """
                desc      2 #1
                variable  2 #1
                """);
        matrix.partialSection("Long texts: range:eq", "long-range-eq-long", "range:eq(., ps:text(2))", PathShapes.LONG, """
                desc      2 #1
                child     2 #1
                variable  2 #1
                """);
        matrix.partialSection("Long texts: range:ne", "long-range-ne-long", "range:ne(., ps:text(2))", PathShapes.LONG, """
                desc      1 3 4 5 6 7 8 9 #8
                child     1 3 4 5 6 7 8 9 #8
                variable  1 3 4 5 6 7 8 9 #8
                """);
        matrix.partialSection("Long texts: range:gt", "long-range-gt-short", "range:gt(., \"hit\")", PathShapes.LONG, """
                desc      2 4 5 7 8 9 #6
                child     2 4 5 7 8 9 #6
                variable  2 4 5 7 8 9 #6
                """);
        matrix.partialSection("Long texts: range:starts-with", "long-range-starts-with", "range:starts-with(., \"hit\")", PathShapes.LONG, """
                desc      1 2 3 5 6 #5
                child     1 2 3 5 6 #5
                variable  1 2 3 5 6 #5
                """);
        matrix.partialSection("Long texts: range:contains", "long-range-contains", "range:contains(., \"x1\")", PathShapes.LONG, """
                desc      2 #1
                child     2 #1
                variable  2 #1
                """);
        matrix.partialSection("Long texts: range:matches", "long-range-matches", "range:matches(., \"hitx+2\")", PathShapes.LONG, """
                desc      5 #1
                child     5 #1
                variable  5 #1
                """);
        matrix.partialSection("Long texts: range:field-eq", "long-field-eq-long", "range:field-eq(\"ps-range\", ps:text(2))", PathShapes.LONG, """
                other-desc  o2 #1
                """);
        matrix.partialSection("Long texts: range:field-starts-with", "long-field-starts-with", "range:field-starts-with(\"ps-range\", \"hit\")", PathShapes.LONG, """
                other-desc  o1 o2 o3 o5 o6 #5
                """);
        matrix.raw("""
                (: A long text is stored, changed and listed as any other. Each test has a collection of its own under the configuration. :)
                declare function ps:long-collection($name, $texts) {
                    let $collection := xmldb:create-collection($ps:COLLECTION, $name)
                    let $stored := xmldb:store($collection, "l.xml", <wrap>{$texts ! <item><t>{ps:text(.)}</t></item>}</wrap>)
                    return $collection
                };
                declare function ps:long-counts($collection) {
                    string-join(for $text in ("hit", ps:text(2), "miss") return count(collection($collection)//item[t = $text]), " ")
                };
                declare %test:assertEquals("2 1 1") function ps:long-text-is-stored() { ps:long-counts(ps:long-collection("long-store", (1, 2, 3, 4))) };
                declare %test:assertEquals("true", "2 1 1") function ps:long-text-is-reindexed() { let $c := ps:long-collection("long-reindex", (1, 2, 3, 4)) return (xmldb:reindex($c), ps:long-counts($c)) };
                declare %test:assertEquals("3 0 1") function ps:long-text-becomes-short() { let $c := ps:long-collection("long-to-short", (1, 2, 3, 4)) let $u := update value collection($c)//item[2]/t with "hit" return ps:long-counts($c) };
                declare %test:assertEquals("1 1 1") function ps:short-text-becomes-long() { let $c := ps:long-collection("short-to-long", (1, 3, 4)) let $u := update value collection($c)//item[1]/t with ps:text(2) return ps:long-counts($c) };
                declare %test:assertEquals("0 0 0") function ps:long-text-is-removed() { let $c := ps:long-collection("long-remove", (1, 2, 3, 4)) return (xmldb:remove($c, "l.xml"), ps:long-counts($c)) };
                declare %test:assertEquals("3:2 40004:1 4:1") function ps:long-text-is-listed() { string-join(collection(ps:long-collection("long-keys", (1, 2, 3, 4)))/util:index-keys-by-qname(xs:QName("t"), "", function($key, $counts) { string-length($key) || ":" || $counts[1] }, 100, "range-index"), " ") };
                (: The fold, the collation and the fields of a node: a text is long by what the index makes of it, not by its own length. :)
                declare function ps:long-elements($name, $elements) {
                    let $collection := xmldb:create-collection($ps:COLLECTION, $name)
                    let $stored := xmldb:store($collection, "l.xml", <wrap>{$elements}</wrap>)
                    return collection($collection)
                };
                declare %test:assertEquals("1 1 2") function ps:long-text-in-any-case() { let $c := ps:long-elements("long-ci", (<longci>{upper-case(ps:text(2))}</longci>, <longci>HIT</longci>)) return string-join((count($c//longci[range:eq(., ps:text(2))]), count($c//longci[range:eq(., "hit")]), count($c//longci[range:starts-with(., "Hit")])), " ") };
                declare %test:assertEquals("1 1 1") function ps:text-with-a-long-collation-key() { let $text := string-join((1 to 15000) ! "&#xE4;") let $c := ps:long-elements("long-collation", (<longcoll>{$text}</longcoll>, <longcoll>b</longcoll>)) return string-join((count($c//longcoll[range:eq(., $text)]), count($c//longcoll[range:lt(., "b")]), count($c//longcoll[range:eq(., "b")])), " ") };
                declare %test:assertEquals("1 0 1") function ps:long-text-found-by-a-wildcard() { let $c := ps:long-elements("long-only", <longonly>{ps:text(2)}</longonly>) return string-join((count($c//*[range:eq(., ps:text(2))]), count($c//*[range:eq(., ps:text(5))]), count($c//*[range:ne(., "hit")])), " ") };
                declare function ps:long-pairs($name) {
                    ps:long-elements($name, (
                        <longpair n="1"><a>{ps:text(2)}</a><b>hit</b></longpair>,
                        <longpair n="2"><a>{ps:text(2)}</a><b>{ps:text(5)}</b></longpair>,
                        <longpair n="3"><a>miss</a><a>{ps:text(2)}</a><b>miss</b></longpair>))
                };
                declare %test:assertEquals("1 #1") function ps:long-text-and-another-field() { let $c := ps:long-pairs("long-pair-1") return ps:answer($c//longpair[a = ps:text(2)][b = "hit"]) };
                declare %test:assertEquals("2 #1") function ps:long-texts-in-two-fields() { let $c := ps:long-pairs("long-pair-2") return ps:answer($c//longpair[range:field-eq(("ps-long-a", "ps-long-b"), ps:text(2), ps:text(5))]) };
                declare %test:assertEquals("3 #1") function ps:long-and-short-text-in-one-field() { let $c := ps:long-pairs("long-pair-3") return ps:answer($c//longpair[a = "miss"][a = ps:text(2)]) };
                declare %test:assertEquals("1 2 3 #3") function ps:long-text-among-many-keys() { let $c := ps:long-pairs("long-pair-4") return ps:answer($c//longpair[a = ((1 to 3000) ! string(.), ps:text(2))]) };
                declare %test:assertEquals("3:1 40004:1") function ps:long-text-is-listed-up-to-the-maximum() { string-join(collection(ps:long-collection("long-keys-max", (1, 2, 4)))/util:index-keys-by-qname(xs:QName("t"), "", function($key, $counts) { string-length($key) || ":" || $counts[1] }, 2, "range-index"), " ") };
                declare %test:assertEquals("3:1 40004:1") function ps:long-text-of-a-field-is-listed() { string-join(ps:long-pairs("long-field-keys")/range:index-keys-for-field("ps-long-b", function($key, $counts) { string-length($key) || ":" || $counts[1] }, 2), " ") };
                """);
        matrix.raw("""
                (: Fast forms stay pre-selected, and forms that cannot be stay evaluated as written: the answers cannot show a
                   lost optimization. Without the optimizer, the fast group is on the known failures list. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison() { collection($ps:COLLECTION || "/flat")//item[. = "hit"] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison-child() { collection($ps:COLLECTION || "/flat")/wrap/item[. = "hit"] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison-among-long-texts() { collection($ps:COLLECTION || "/long")//item[. = "hit"] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--range-eq() { collection($ps:COLLECTION || "/flat")//item[range:eq(., "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range']) and empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:as-written--range-eq-of-a-child-on-a-sibling-axis() { collection($ps:COLLECTION || "/flat")//item/following-sibling::other[range:eq(t, "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison-on-a-field() { collection($ps:COLLECTION || "/flat")//other[t = "hit"] };
                (: A direct range:field-* call is never pre-selected, only a comparison the optimizer rewrites to a field. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range']) and empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:as-written--field-eq() { collection($ps:COLLECTION || "/flat")//other[range:field-eq("ps-range", "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'range']) and empty($result//stats:index[@optimization-level eq 'OPTIMIZED'])") function ps:as-written--unanchored-matches-of-self() { collection($ps:COLLECTION || "/flat")//item[matches(., "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'range']) and empty($result//stats:index[@optimization-level eq 'OPTIMIZED'])") function ps:as-written--unanchored-matches-of-a-child() { collection($ps:COLLECTION || "/flat")//item[matches(t, "hit")] };
                (: An anchored pattern means the same in XPath and in Lucene, so the optimizer sends it to the range index; an unanchored one stays with fn:matches. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-self() { collection($ps:COLLECTION || "/flat")//item[matches(., "^hit$")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-a-child() { collection($ps:COLLECTION || "/flat")//item[matches(t, "^hi")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-an-attribute() { collection($ps:COLLECTION || "/flat")//item[matches(@a, "it$")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-ignoring-case() { collection($ps:COLLECTION || "/flat")//item[matches(t, "^HIT$", "i")] };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-self() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(., "^hit$")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-a-child() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(t, "^hi")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-an-attribute() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(@a, "it$")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-ignoring-case() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(t, "^HIT$", "i")]) };
                """);
        matrix.raw("""
                (: The index rewrite is kept inside other expressions: a step with a predicate, as a path and as a lone step under collection()/wrap ! ( ... ). :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-try() { try { collection($ps:COLLECTION || "/flat")//item[. = "hit"] } catch * { () } };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-switch() { switch (1) case 1 return collection($ps:COLLECTION || "/flat")//item[. = "hit"] default return () };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-typeswitch() { typeswitch (1) case xs:integer return collection($ps:COLLECTION || "/flat")//item[. = "hit"] default return () };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-switch-case-value() { switch (1) case (collection($ps:COLLECTION || "/flat")//item[. = "hit"] ! 1)[1] return 1 default return 2 };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-treat-as() { (collection($ps:COLLECTION || "/flat")//item[. = "hit"]) treat as element()* };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-instance-of() { (collection($ps:COLLECTION || "/flat")//item[. = "hit"]) instance of element()* };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-castable-as() { (collection($ps:COLLECTION || "/flat")//item[. = "hit"] castable as xs:string) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-map-value() { map { "k": collection($ps:COLLECTION || "/flat")//item[. = "hit"] }?k };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-array-member() { [ collection($ps:COLLECTION || "/flat")//item[. = "hit"] ]?1 };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-array-constructor() { array { collection($ps:COLLECTION || "/flat")//item[. = "hit"] }?* };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-if() { if (true()) then collection($ps:COLLECTION || "/flat")//item[. = "hit"] else () };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-let() { let $x := collection($ps:COLLECTION || "/flat")//item[. = "hit"] return $x };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-for() { for $x in collection($ps:COLLECTION || "/flat")//item[. = "hit"] return $x };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-some() { some $x in collection($ps:COLLECTION || "/flat")//item[. = "hit"] satisfies true() };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-arrow() { (collection($ps:COLLECTION || "/flat")//item[. = "hit"]) => count() };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-range() { (1 to count(collection($ps:COLLECTION || "/flat")//item[. = "hit"])) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-function-argument() { (function($n) { $n })(collection($ps:COLLECTION || "/flat")//item[. = "hit"]) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-simple-map() { collection($ps:COLLECTION || "/flat")//item[. = "hit"] ! string(@n) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-try() { collection($ps:COLLECTION || "/flat")/wrap ! ( try { item[. = "hit"] } catch * { () } ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-switch() { collection($ps:COLLECTION || "/flat")/wrap ! ( switch (1) case 1 return item[. = "hit"] default return () ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-typeswitch() { collection($ps:COLLECTION || "/flat")/wrap ! ( typeswitch (1) case xs:integer return item[. = "hit"] default return () ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-switch-case-value() { collection($ps:COLLECTION || "/flat")/wrap ! ( switch (1) case (item[. = "hit"] ! 1) return 1 default return 2 ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-treat-as() { collection($ps:COLLECTION || "/flat")/wrap ! ( (item[. = "hit"]) treat as element()* ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-instance-of() { collection($ps:COLLECTION || "/flat")/wrap ! ( (item[. = "hit"]) instance of element()* ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-castable-as() { collection($ps:COLLECTION || "/flat")/wrap ! ( (item[. = "hit"] castable as xs:string) ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-map-value() { collection($ps:COLLECTION || "/flat")/wrap ! ( map { "k": item[. = "hit"] }?k ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-array-member() { collection($ps:COLLECTION || "/flat")/wrap ! ( [ item[. = "hit"] ]?1 ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-array-constructor() { collection($ps:COLLECTION || "/flat")/wrap ! ( array { item[. = "hit"] }?* ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-if() { collection($ps:COLLECTION || "/flat")/wrap ! ( if (true()) then item[. = "hit"] else () ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-let() { collection($ps:COLLECTION || "/flat")/wrap ! ( let $x := item[. = "hit"] return $x ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-for() { collection($ps:COLLECTION || "/flat")/wrap ! ( for $x in item[. = "hit"] return $x ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-some() { collection($ps:COLLECTION || "/flat")/wrap ! ( some $x in item[. = "hit"] satisfies true() ) };
                declare %test:pending("A lone step under => is rewritten when the query is compiled but shows no index event at run time; not explained (#2092)") %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-arrow() { collection($ps:COLLECTION || "/flat")/wrap ! ( (item[. = "hit"]) => count() ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-range() { collection($ps:COLLECTION || "/flat")/wrap ! ( (1 to count(item[. = "hit"])) ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-function-argument() { collection($ps:COLLECTION || "/flat")/wrap ! ( (function($n) { $n })(item[. = "hit"]) ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--step-in-simple-map() { collection($ps:COLLECTION || "/flat")/wrap ! ( item[. = "hit"] ! string(@n) ) };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--in-outer-predicate() { collection($ps:COLLECTION || "/flat")/wrap[item[. = "hit"]] };
                """);
        addWhereClauses(matrix);
        addOrs(matrix);
        addQuantifiedMatches(matrix);
        return matrix;
    }

    static Matrix noIndex() {
        final Matrix matrix = new Matrix("noindex")
                .index("");

        // nodes that are not found from the step, https://github.com/eXist-db/exist/issues/7178
        matrix.variable("declare variable $ps:HITS := collection($ps:COLLECTION || \"/flat\")//t[. = \"hit\"];")
                .variable("declare variable $ps:NONE := collection($ps:COLLECTION || \"/flat\")//nothing;");
        matrix.section("A range comparison", "eq", ". = \"hit\"", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #12
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #18
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            #0
                nested-desc             c1 c2 c3 #3
                nested-any              c1 c2 c3 #3
                nested-first            #0
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                pos-first               #0
                pos-second              1 2 3 #3
                pos-after               1 2 3 #3
                doc-filter              #0
                doc-variable            #0
                doc-self                #0
                doc-one                 #0
                doc-root                #0
                doc-root-step           #0
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """);
        matrix.section("fn:matches", "matches", "matches(., \"hit\")", PathShapes.STEP, MATCHES_HITS);
        matrix.section("A range comparison on a child", "eq-child", "t = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A range comparison on an attribute", "eq-attribute", "@a = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:matches on a child", "matches-child", "matches(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:contains on a child", "contains-child", "contains(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on an attribute", "key-by-item-attribute", "@a = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 #5
                wildcard-desc      10 2 4 6 8 #5
                union              10 2 4 6 8 #5
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on a child", "key-by-item-child", "t = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                wildcard-desc      10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                union              10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  o10 o4 o5 o6 o7 o8 o9 #7
                nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
                nested-desc        c10 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #17
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that is another path of the item", "key-is-path-of-item", "t = @a", PathShapes.ARGUMENT, """
                desc               1 10 2 3 4 5 6 7 8 9 #10
                child              1 10 2 3 4 5 6 7 8 9 #10
                desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
                self               1 10 2 3 4 5 6 7 8 9 #10
                wildcard           1 10 2 3 4 5 6 7 8 9 #10
                wildcard-desc      1 10 2 3 4 5 6 7 8 9 #10
                union              1 10 2 3 4 5 6 7 8 9 #10
                variable           1 10 2 3 4 5 6 7 8 9 #10
                two-filters        10 2 3 4 5 6 7 8 9 #9
                typed-argument     1 10 2 3 4 5 6 7 8 9 #10
                parent             1 10 2 3 4 5 6 7 8 9 #10
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 3 4 5 6 7 8 9 #9
                narrowed           10 3 4 5 6 7 8 9 #8
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the size of the focus", "key-by-last", "@a = (if (last() = 1) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           10 4 5 6 7 8 9 #7
                wildcard-desc      10 4 5 6 7 8 9 #7
                union              10 4 5 6 7 8 9 #7
                variable           10 4 5 6 7 8 9 #7
                two-filters        10 4 5 6 7 8 9 #7
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("After a sequence that was empty: a comparison on an attribute", "after-nothing-eq-attribute", "@a = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a comparison on a child", "after-nothing-eq-child", "t = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:matches on a child", "after-nothing-matches-child", "matches(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:contains on a child", "after-nothing-contains-child", "contains(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a quantified fn:matches", "after-nothing-quantified", "some $s in t satisfies matches($s, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("A variable compared with a child", "var-on-the-left", "$ps:HITS = t", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child compared with a variable", "var-on-the-right", "t = $ps:HITS", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A path into another document", "other-document", "doc($ps:COLLECTION || \"/flat/d1.xml\")//t = t", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A variable filtered by position, as a search key", "var-positional-key", "t = $ps:HITS[1]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through a simple map", "simple-map", "t[. = \"hit\"] ! .", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through an arrow", "arrow", "t[. = \"hit\"] => reverse()", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through an array lookup", "array-lookup", "[ t[. = \"hit\"] ]?1", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through a map lookup", "map-lookup", "map { \"a\": t[. = \"hit\"] }?a", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child united with an empty variable", "union-with-var", "t[. = \"hit\"] | $ps:NONE", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("An empty variable", "var-empty", "$ps:NONE", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("fn:not of a variable", "not-var", "not($ps:HITS)", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A variable as the predicate", "var-value", "$ps:HITS", PathShapes.ARGUMENT, ARGUMENT_ALL);
        matrix.section("A variable filtered by position", "var-positional", "$ps:HITS[1]", PathShapes.ARGUMENT, ARGUMENT_ALL);
        matrix.section("fn:not of an empty variable", "not-empty-var", "not($ps:NONE)", PathShapes.ARGUMENT, ARGUMENT_ALL);
        // a let clause leaves the focus alone
        matrix.section("A let returning a child", "let-child", "let $v := 1 return t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning a path from the item", "let-self-path", "let $v := 1 return ./t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let binding a search key", "let-key", "let $v := \"hit\" return t = $v", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning its variable", "let-variable", "let $v := t[. = \"hit\"] return $v", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let binding a key from the item", "let-item-key", "let $k := @a return t != $k", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A let binding the item", "let-from-item", "let $v := . return $v/t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("Two let clauses", "let-nested", "let $a := 1 let $b := \"hit\" return t[. = $b]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let with a position", "let-position", "let $v := 1 return t[position() = $v][. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning nodes from outside", "let-outside", "let $v := 1 return $ps:HITS", PathShapes.ARGUMENT, ARGUMENT_ALL);
        addWhereClauses(matrix);
        addOrs(matrix);
        addQuantifiedMatches(matrix);
        return matrix;
    }

    /** Conditions of a where clause: some that can become a predicate of the path, some that cannot, some of both kinds. */
    private static void addWhereClauses(final Matrix matrix) {
        matrix.section("A where clause that compares a child", "where-eq", "$i/t = \"hit\"", PathShapes.WHERE, WHERE_HITS);
        matrix.section("A where clause that compares a descendant", "where-descendant", "$i//t = \"hit\"", PathShapes.WHERE, """
                desc               1 2 3 #3
                child              1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                paren-path         1 2 3 #3
                variable           1 2 3 #3
                from-variable      1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                pred-before        2 3 #2
                pos-first          #0
                pos-second         1 2 3 #3
                pos-last           1 2 3 #3
                nested-child       t1 t2 t3 #3
                nested-desc        c1 c2 c3 t1 t2 t3 #6
                nested-any         c1 c2 c3 t1 t2 t3 #6
                nested-first       t1 t2 t3 #3
                nested-first-any   c1 c2 c3 t1 t2 t3 #6
                for-before         1 2 3 #3
                let-between        1 2 3 #3
                let-after          1 2 3 #3
                order-by           1 2 3 #3
                two-wheres         2 3 #2
                same-variable      o1 o2 o3 #3
                in-predicate       1 2 3 #3
                position           1 2 3 #3
                declared-type      1 2 3 #3
                allowing-empty     1 2 3 #3
                """);
        matrix.section("A where clause that calls fn:contains", "where-contains", "contains($i/t, \"hit\")", PathShapes.WHERE, WHERE_HITS);
        matrix.section("A where clause of two conditions", "where-and", "$i/t = \"hit\" and string-length($i/@n) lt 3", PathShapes.WHERE, WHERE_HITS);
        matrix.section("A where clause of two conditions, one on the item as a value", "where-and-value", "$i/t = \"hit\" and string($i) ne \"x\"", PathShapes.WHERE, WHERE_HITS);
        matrix.section("A where clause with a predicate in its path", "where-exists", "exists($i/t[. = \"hit\"])", PathShapes.WHERE, WHERE_HITS);
        matrix.section("A where clause that binds the variable again", "where-rebinds", "some $i in $i/t satisfies $i = \"hit\"", PathShapes.WHERE, WHERE_HITS);
        matrix.partialSection("A where clause that compares two paths of the item", "where-two-paths", "$i/t = $i/@a", PathShapes.WHERE, """
                child         1 10 2 3 4 5 6 7 8 9 #10
                union         1 10 2 3 4 5 6 7 8 9 #10
                pred-before   10 2 3 4 5 6 7 8 9 #9
                nested-desc   #0
                """);
        matrix.partialSection("A where clause that is a number", "where-number", "count($i/t)", PathShapes.WHERE, """
                child         1 10 2 3 4 5 6 7 8 9 #10
                union         1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #20
                pos-second    1 10 2 3 4 5 6 7 8 9 #10
                """)
                .note("union", "As a predicate the number would be a position");
    }

    /** A predicate that is an {@code or}, which selects what the union of the step with each condition selects. */
    private static void addOrs(final Matrix matrix) {
        matrix.section("An or of two conditions on the node, which find some nodes twice", "or-self",
                ". = \"hit\" or matches(., \"hit\")", PathShapes.STEP, MATCHES_HITS);
        matrix.section("An or of three conditions, one on an attribute without an index", "or-three",
                "t = \"hit\" or @a = \"hit\" or @n = \"5\"", PathShapes.ARGUMENT, ARGUMENT_HITS_AND_FIVE);
        matrix.section("An or of an and and a comparison", "or-and",
                "(t = \"hit\" and @n != \"5\") or @n = \"5\"", PathShapes.ARGUMENT, ARGUMENT_HITS_AND_FIVE);
        matrix.section("An or in a step of a nested path", "or-nested",
                ".//t[. = \"hit\" or . = \"none\"]", PathShapes.ARGUMENT, DESCENDANT_HITS);
        matrix.section("An or in a step before the last one of a nested path", "or-nested-parent",
                ".//t[. = \"hit\" or . = \"none\"]/..", PathShapes.ARGUMENT, DESCENDANT_HITS);
        matrix.section("fn:not of an or", "not-or",
                "not(t = \"hit\" or @a = \"hit\")", PathShapes.ARGUMENT, ARGUMENT_MISSES);
        matrix.section("An or with fn:not of a comparison", "or-not",
                "@n = \"5\" or not(t = \"miss\")", PathShapes.ARGUMENT, """
                desc               1 2 3 5 #4
                child              1 2 3 5 #4
                desc-after-child   1 2 3 5 #4
                self               1 2 3 5 #4
                wildcard           1 2 3 5 o1 o2 o3 #7
                wildcard-desc      1 2 3 5 o1 o2 o3 #37
                union              1 2 3 5 o1 o2 o3 #7
                variable           1 2 3 5 #4
                two-filters        2 3 5 #3
                typed-argument     1 2 3 5 #4
                parent             1 2 3 5 #4
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 5 #3
                narrowed           3 5 #2
                for                1 2 #2
                doc-filter         #10
                """);
        matrix.section("An or that holds a number", "or-number",
                "1 or t = \"hit\"", PathShapes.ARGUMENT, ARGUMENT_ALL);
        matrix.partialSection("An or that holds a position", "or-position",
                "t = \"hit\" or position() = 2", """
                child              1 2 3 #3
                wildcard           1 2 3 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #13
                union              1 2 3 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #13
                pos-second         1 2 3 #3
                """);
        matrix.section("A where clause that is an or", "where-or",
                "$i/t = \"hit\" or $i/@a = \"hit\"", PathShapes.WHERE, WHERE_HITS);
    }

    /** A quantified {@code fn:matches}, which selects what the call selects as a predicate of its path. */
    private static void addQuantifiedMatches(final Matrix matrix) {
        matrix.section("A quantified fn:matches on a child", "some-child",
                "some $s in t satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A quantified fn:matches on a child, with flags", "some-flags",
                "some $s in t satisfies matches($s, \"HIT\", \"i\")", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A quantified fn:matches on a descendant", "some-descendant",
                "some $s in .//t satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, DESCENDANT_HITS);
        matrix.section("A quantified fn:matches on any child", "some-wildcard",
                "some $s in * satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, DESCENDANT_HITS);
        matrix.section("fn:matches in a predicate of any child", "matches-wildcard",
                "*[matches(., \"hit\")]", PathShapes.ARGUMENT, DESCENDANT_HITS);
        matrix.partialSection("A quantified fn:matches on an attribute", "some-attribute",
                "some $s in @a satisfies matches($s, \"hit\")", """
                child              1 2 3 #3
                wildcard           1 2 3 #3
                nested-desc        #0
                pred-before        2 3 #2
                """);
        matrix.section("A quantified fn:matches on a path with an or", "some-or",
                "some $s in t[. = \"hit\" or . = \"miss\"] satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A quantified fn:matches in an or", "or-some",
                "(some $s in t satisfies matches($s, \"hit\")) or @n = \"5\"", PathShapes.ARGUMENT, ARGUMENT_HITS_AND_FIVE);
        matrix.partialSection("A quantified fn:matches on the first of a path", "some-first",
                "some $s in ../item[1] satisfies matches($s, \"hit\")", """
                child              1 2 3 #3
                pos-first          #0
                pos-second         #0
                """);
        matrix.partialSection("A quantified fn:matches on the second of a path", "some-second",
                "some $s in ../item[2] satisfies matches($s, \"hit\")", """
                child              #0
                pos-first          m1 m2 m3 #3
                pos-second         1 2 3 #3
                """);
        matrix.section("fn:not of a quantified fn:matches", "not-some",
                "not(some $s in t satisfies matches($s, \"hit\"))", PathShapes.ARGUMENT, ARGUMENT_MISSES);
        matrix.section("A quantified fn:not of fn:matches", "some-not",
                "some $s in t satisfies not(matches($s, \"miss\"))", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A quantified fn:matches on a value made from the item", "some-value",
                "some $s in t satisfies matches(upper-case($s), \"hit\")", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A quantified fn:matches with a pattern made by a function", "some-pattern-value",
                "some $s in t satisfies matches($s, upper-case(\"hit\"))", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A quantified fn:matches over values made from a path", "some-values",
                "some $s in upper-case(t) satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("Every item of a path matches", "every-child",
                "every $s in t satisfies matches($s, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #36
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #10
                """);
        matrix.section("A where clause that is a quantified fn:matches", "where-some",
                "some $s in $i/t satisfies matches($s, \"hit\")", PathShapes.WHERE, WHERE_HITS);
    }
}
