(:
 : eXist-db Open Source Native XML Database
 : Copyright (C) 2001 The eXist-db Authors
 :
 : info@exist-db.org
 : http://www.exist-db.org
 :
 : This library is free software; you can redistribute it and/or
 : modify it under the terms of the GNU Lesser General Public
 : License as published by the Free Software Foundation; either
 : version 2.1 of the License, or (at your option) any later version.
 :
 : This library is distributed in the hope that it will be useful,
 : but WITHOUT ANY WARRANTY; without even the implied warranty of
 : MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 : Lesser General Public License for more details.
 :
 : You should have received a copy of the GNU Lesser General Public
 : License along with this library; if not, write to the Free Software
 : Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 :)
xquery version "3.1";

(:
 : A predicate on a union is answered by the index like the same predicate on each of its branches (#2363):
 : (collection(...)//ufa | collection(...)//ufb)[@ufk = 'k7']. The pragma evaluates the union once, asks the index
 : about it, and filters what it evaluated, so a union that the index cannot answer is evaluated once, not twice,
 : and a positional predicate sees the items it saw before: the oracle of those is the same position of the union
 : without a predicate.
 :)
module namespace uf="http://exist-db.org/xquery/range/union-filter/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $uf:C := "/db/uf-range";
declare variable $uf:BARE := "/db/uf-bare";
declare variable $uf:LOG := "/db/uf-log";

declare variable $uf:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range>
            <create qname="@ufk" type="xs:string"/>
            <create qname="@ufrn" type="xs:integer"/>
        </range></index>
    </collection>;

declare
    %test:setUp
function uf:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "uf-range"),
    xmldb:store("/db/system/config/db/uf-range", "collection.xconf", $uf:CONFIG),
    xmldb:create-collection("/db", "uf-range"),
    xmldb:store($uf:C, "d1.xml", <ufdoc>{for $i in 1 to 20 return <ufa ufk="k{$i}" ufrn="{$i}"/>}</ufdoc>),
    xmldb:store($uf:C, "d2.xml", <ufdoc>{for $i in 1 to 5 return <ufb ufk="j{$i}" ufrn="{$i}"/>}</ufdoc>),
    xmldb:create-collection("/db", "uf-bare"),
    xmldb:store($uf:BARE, "b.xml", <ufdoc><ufb ufk="k7" ufrn="7"/><ufb ufk="z" ufrn="9"/></ufdoc>),
    xmldb:create-collection("/db", "uf-log"),
    xmldb:store($uf:LOG, "log.xml", <log/>)
};

declare
    %test:tearDown
function uf:teardown() {
    xmldb:remove($uf:C),
    xmldb:remove($uf:BARE),
    xmldb:remove($uf:LOG),
    xmldb:remove("/db/system/config/db/uf-range")
};

declare variable $uf:U := "(collection('/db/uf-range')//ufa | collection('/db/uf-range')//ufb)";

(: the index answers the predicate on the union :)
declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function uf:attribute-uses-index() {
    (collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufk = 'k7']
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function uf:number-uses-index() {
    (collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufrn < 3]
};

declare %test:assertEquals("k7") function uf:attribute-answer() {
    (collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufk = 'k7']/@ufk/string()
};

declare %test:assertEquals(4) function uf:number-answer() {
    count((collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufrn < 3])
};

declare %test:assertEquals("j2", "k2") function uf:both-branches-answer() {
    (collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufk = ('k2', 'j2')]/@ufk/string() => sort()
};

(: a positional predicate sees the items it saw before: the same position of the union :)
declare %test:assertTrue function uf:first-matches-the-union() {
    let $u := (collection($uf:C)//ufa | collection($uf:C)//ufb)
    return $u[1] is subsequence($u, 1, 1)
};

declare %test:assertTrue function uf:last-matches-the-union() {
    let $u := (collection($uf:C)//ufa | collection($uf:C)//ufb)
    return (collection($uf:C)//ufa | collection($uf:C)//ufb)[last()] is subsequence($u, count($u), 1)
};

declare %test:assertTrue function uf:second-matches-the-union() {
    let $u := (collection($uf:C)//ufa | collection($uf:C)//ufb)
    return (collection($uf:C)//ufa | collection($uf:C)//ufb)[2] is subsequence($u, 2, 1)
};

declare %test:assertTrue function uf:position-matches-the-union() {
    let $u := (collection($uf:C)//ufa | collection($uf:C)//ufb)
    return (collection($uf:C)//ufa | collection($uf:C)//ufb)[position() = 2] is subsequence($u, 2, 1)
};

(: a comparison and then a position: the position counts among the items that passed the comparison :)
declare %test:assertTrue function uf:comparison-then-position-matches() {
    let $passed := for $n in (collection($uf:C)//ufa | collection($uf:C)//ufb) where $n/@ufrn < 3 return $n
    return (collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufrn < 3][2] is $passed[2]
};

declare %test:assertTrue function uf:position-then-comparison-matches() {
    let $u := (collection($uf:C)//ufa | collection($uf:C)//ufb)
    return count((collection($uf:C)//ufa | collection($uf:C)//ufb)[3][@ufrn < 5]) = count(subsequence($u, 3, 1)[@ufrn < 5])
};

(: a branch that the index does not hold: the whole union is answered as written, and the answer is the same :)
declare %test:assertEquals(2) function uf:branch-without-index-answer() {
    count((collection($uf:C)//ufa | collection($uf:BARE)//ufb)[@ufk = 'k7'])
};

declare
    %test:stats
    %test:assertXPath("not(exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']))")
function uf:branch-without-index-does-not-use-index() {
    (collection($uf:C)//ufa | collection($uf:BARE)//ufb)[@ufk = 'k7']
};

(: nodes in memory :)
declare %test:assertEquals("b") function uf:in-memory-answer() {
    (<r><ufa ufk="a"/></r>/ufa | <r><ufb ufk="b"/></r>/ufb)[@ufk = 'b']/@ufk/string()
};

(: a union relative to the context, inside a predicate :)
declare %test:assertEquals(1) function uf:relative-union-answer() {
    count(collection($uf:C)/ufdoc[(ufa | ufb)[@ufk = 'k7']])
};

declare %test:assertEquals(2) function uf:relative-union-number-answer() {
    count(collection($uf:C)/ufdoc[count((ufa | ufb)[@ufrn < 3]) = 2])
};

(: the union is evaluated once, whether the index answers it or not: each branch writes a line to a log when it is evaluated :)
declare function uf:a() {
    let $_ := update insert <c/> into doc($uf:LOG || "/log.xml")/log
    return collection($uf:C)//ufa
};

declare function uf:b() {
    let $_ := update insert <c/> into doc($uf:LOG || "/log.xml")/log
    return collection($uf:C)//ufb
};

declare %test:assertEquals(2) function uf:base-is-evaluated-once() {
    let $_ := update delete doc($uf:LOG || "/log.xml")/log/c
    let $found := (uf:a() | uf:b())[@ufk = 'k7']
    return count(doc($uf:LOG || "/log.xml")/log/c)
};

(: the same expression is evaluated again after the data changed: the decision of the first evaluation is not kept :)
declare function uf:count-k99() {
    count((collection($uf:C)//ufa | collection($uf:C)//ufb)[@ufk = 'k99'])
};

declare %test:assertEquals(0, 1) function uf:expression-evaluated-again-sees-new-data() {
    let $first := uf:count-k99()
    let $_ := xmldb:store($uf:C, "d3.xml", <ufdoc><ufa ufk="k99" ufrn="99"/></ufdoc>)
    let $second := uf:count-k99()
    let $__ := xmldb:remove($uf:C, "d3.xml")
    return ($first, $second)
};
