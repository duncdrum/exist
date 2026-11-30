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
 : A where clause that is a filter in disguise is answered by the index like the same predicate on the source:
 : for $i in collection(...)//wfw where $i/@wfk = 'k7' reads like collection(...)//wfw[@wfk = 'k7']. The optimizer
 : moves the condition into a predicate of the source only where that gives the same items; every other shape is
 : evaluated as written, and the answers below pin both kinds (a positional variable, a declared type, a number that
 : would become a position, a variable used as a value, a clause in between).
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time, and the database's trace would
 : show their index uses too, or lose this one when another file clears it.
 :)
module namespace wf="http://exist-db.org/xquery/range/where-filter/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $wf:C := "/db/wf-range";
declare variable $wf:BARE := "/db/wf-bare";

declare variable $wf:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range>
            <create qname="@wfk" type="xs:string"/>
            <create qname="@wfrn" type="xs:integer"/>
            <create qname="wfid" type="xs:string"/>
        </range></index>
    </collection>;

declare
    %test:setUp
function wf:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "wf-range"),
    xmldb:store("/db/system/config/db/wf-range", "collection.xconf", $wf:CONFIG),
    xmldb:create-collection("/db", "wf-range"),
    xmldb:store($wf:C, "d1.xml", <doc>{for $i in 1 to 20 return <wfw wfk="k{$i}" wfrn="{$i}"><wfid>id-{$i}</wfid></wfw>}</doc>),
    xmldb:store($wf:C, "d2.xml", <doc>{for $i in 1 to 5 return <wfw wfk="j{$i}" wfrn="{$i}"><wfid>jd-{$i}</wfid></wfw>}</doc>),
    xmldb:create-collection("/db", "wf-bare"),
    xmldb:store($wf:BARE, "b.xml", <doc>{for $i in 1 to 3 return <wfw wfk="k{$i}" wfrn="{$i}"><wfid>id-{$i}</wfid></wfw>}</doc>)
};

declare
    %test:tearDown
function wf:teardown() {
    xmldb:remove($wf:C),
    xmldb:remove($wf:BARE),
    xmldb:remove("/db/system/config/db/wf-range")
};

declare variable $wf:SRC := "collection('/db/wf-range')//wfw";

(: the index answers the condition :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:attribute-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfk = 'k7' return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:number-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfrn < 3 return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:child-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/wfid = 'id-7' return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:and-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfk = 'k7' and $i/@wfrn = 7 return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:clause-after-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfrn < 3 order by $i/@wfk return $i
};

(: the same condition, which is not moved, does not (a positional variable is a position among all the items) :)
declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function wf:positional-variable-does-not-use-index() {
    for $i at $p in collection('/db/wf-range')//wfw where $i/@wfk = 'k7' return $p
};

declare %test:assertEquals("k7") function wf:attribute-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/@wfk = 'k7' return $i/@wfk/string()")
};

declare %test:assertEquals(4) function wf:number-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where $i/@wfrn < 3 return $i)")
};

declare %test:assertEquals("id-7") function wf:child-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/wfid = 'id-7' return $i/wfid/string()")
};

declare %test:assertEquals("k7") function wf:and-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/@wfk = 'k7' and $i/@wfrn = 7 return $i/@wfk/string()")
};

declare %test:assertEquals("k1", "j1", "k2", "j2") function wf:order-by-after-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/@wfrn < 3 order by $i/@wfrn, $i/@wfk descending return $i/@wfk/string()")
};

(: the same condition over a collection without the index and over nodes in memory :)
declare %test:assertEquals("k2") function wf:no-index-answer() {
    util:eval("for $i in collection('/db/wf-bare')//wfw where $i/@wfk = 'k2' return $i/@wfk/string()")
};

declare %test:assertEquals("b") function wf:in-memory-answer() {
    util:eval("for $i in <r><w k='a'/><w k='b'/></r>/w where $i/@k = 'b' return $i/@k/string()")
};

(: not moved: the variable is used, and the clause says what the position of an item is before the where :)
declare %test:assertEquals(2) function wf:positional-variable-answer() {
    util:eval("for $i at $p in collection('/db/wf-bare')//wfw where $i/@wfk = 'k2' return $p")
};

declare %test:assertEquals(1) function wf:let-between-answer() {
    util:eval("for $i in " || $wf:SRC || " let $y := 1 where $i/@wfk = 'k7' return $y")
};

(: not moved: the number would become a position, so only the first item would remain :)
declare %test:assertEquals(25) function wf:number-condition-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where count($i/@wfk) return $i)")
};

(: not moved: the variable is a value in the condition :)
declare %test:assertEquals(25) function wf:variable-as-operand-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where $i/@wfk = $i/@wfk return $i)")
};

declare %test:assertEquals(0) function wf:allowing-empty-answer() {
    util:eval("count(for $i allowing empty in " || $wf:SRC || "[@wfk = 'none'] where $i/@wfk = 'k7' return 1)")
};

(: not moved: a declared type is checked on every item before the where :)
declare %test:assertEquals("k7") function wf:declared-type-answer() {
    util:eval("for $i as element() in " || $wf:SRC || " where $i/@wfk = 'k7' return $i/@wfk/string()")
};

(: a value comparison is a comparison too :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:value-comparison-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfk eq 'k7' return $i
};

declare %test:assertEquals("k7") function wf:value-comparison-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/@wfk eq 'k7' return $i/@wfk/string()")
};

(: a condition is split at and: the conjunct that can move does, the one that names the variable as a value stays :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:mixed-condition-uses-index() {
    for $i in collection('/db/wf-range')//wfw where $i/@wfk = 'k7' and string($i) = 'id-7' return $i
};

declare %test:assertEquals("k7") function wf:mixed-condition-answer() {
    util:eval("for $i in " || $wf:SRC || " where $i/@wfk = 'k7' and string($i) = 'id-7' return $i/@wfk/string()")
};

declare %test:assertEquals(0) function wf:mixed-condition-residual-decides-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where $i/@wfk = 'k7' and string($i) = 'id-8' return $i)")
};

(: only a conjunct that is not movable: nothing moves, and the answer is the same :)
declare %test:assertEquals(1) function wf:only-residual-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where string($i) = 'id-7' return $i)")
};

declare %test:assertEquals(2) function wf:or-answer() {
    util:eval("count(for $i in " || $wf:SRC || " where $i/@wfk = 'k7' or $i/@wfk = 'k8' return $i)")
};

(: a function call around the path :)
declare %test:assertEquals("k7") function wf:function-argument-answer() {
    util:eval("for $i in " || $wf:SRC || " where exists($i/wfid[. = 'id-7']) return $i/@wfk/string()")
};

(: the rewrite reaches a function body, a function item and a for inside a predicate or another for :)
declare %private function wf:function-body-uses-index-f($c as xs:string) {
    for $i in collection($c)//wfw where $i/@wfk = 'k7' return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:function-body-uses-index() {
    wf:function-body-uses-index-f('/db/wf-range')
};

declare %private function wf:function-item-uses-index-f($c as xs:string) {
    for $i in collection($c)//wfw where $i/@wfk = 'k7' return $i
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function wf:function-item-uses-index() {
    let $f := wf:function-item-uses-index-f#1 return $f('/db/wf-range')
};

declare %test:assertEquals("k7") function wf:function-item-answer() {
    util:eval("declare function local:f($c as xs:string) { for $i in collection($c)//wfw where $i/@wfk = 'k7' return $i/@wfk/string() }; let $f := local:f#1 return $f('/db/wf-range')")
};

declare %test:assertEquals(1) function wf:in-predicate-answer() {
    util:eval("count(collection('/db/wf-range')/doc[exists(for $i in wfw where $i/@wfk = 'k7' return $i)])")
};

declare %test:assertEquals("k7") function wf:nested-for-answer() {
    util:eval("for $a in collection('/db/wf-range')/doc for $i in $a/wfw where $i/@wfk = 'k7' return $i/@wfk/string()")
};
