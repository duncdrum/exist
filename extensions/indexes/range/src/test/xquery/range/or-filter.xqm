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
 : A predicate that is an or of conditions the index answers, PATH/step[A or B], is answered by the index like the union
 : it stands for, PATH/(step[A] | step[B]). The optimizer rewrites the step into the union only where that gives the same
 : items in the same order; every other shape is evaluated as written, and the answers below pin both kinds (a condition
 : that reads the position, a number, the context item, a second predicate of the step, a condition without an index).
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time, and the database's trace would
 : show their index uses too, or lose this one when another file clears it.
 :)
module namespace orf="http://exist-db.org/xquery/range/or-filter/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $orf:C := "/db/of-range";
declare variable $orf:BARE := "/db/of-bare";

declare variable $orf:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range>
            <create qname="@ofk" type="xs:string"/>
            <create qname="ofid" type="xs:string"/>
        </range></index>
    </collection>;

declare
    %test:setUp
function orf:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "of-range"),
    xmldb:store("/db/system/config/db/of-range", "collection.xconf", $orf:CONFIG),
    xmldb:create-collection("/db", "of-range"),
    xmldb:store($orf:C, "d1.xml", <doc>{for $i in 1 to 20 return <ofw ofk="k{$i}"><ofid>id-{$i}</ofid><ofid>ID-X{$i}</ofid></ofw>}</doc>),
    xmldb:store($orf:C, "d2.xml", <doc>{for $i in 1 to 5 return <ofw ofk="j{$i}"><ofid>jd-{$i}</ofid></ofw>}</doc>),
    xmldb:create-collection("/db", "of-bare"),
    xmldb:store($orf:BARE, "b.xml", <doc>{for $i in 1 to 3 return <ofw ofk="k{$i}"><ofid>id-{$i}</ofid></ofw>}</doc>)
};

declare
    %test:tearDown
function orf:teardown() {
    xmldb:remove($orf:C),
    xmldb:remove($orf:BARE),
    xmldb:remove("/db/system/config/db/of-range")
};

declare variable $orf:SRC := "collection('/db/of-range')//ofw";

(: the index answers the or :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:attributes-use-index() {
    count(collection('/db/of-range')//ofw[@ofk = 'k7' or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:child-and-attribute-use-index() {
    count(collection('/db/of-range')//ofw[ofid = 'id-7' or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:matches-and-comparison-use-index() {
    count(collection('/db/of-range')//ofw[matches(@ofk, '^k7$') or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:three-conditions-use-index() {
    count(collection('/db/of-range')//ofw[@ofk = 'k3' or ofid = 'id-5' or matches(@ofk, '^j2$')])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:step-in-the-middle-uses-index() {
    count(collection('/db/of-range')//ofw[@ofk = 'k7' or @ofk = 'k9']/ofid)
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:child-axis-uses-index() {
    count(collection('/db/of-range')/doc/ofw[@ofk = 'k7' or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:variable-key-uses-index() {
    let $k := 'k7' return count(collection('/db/of-range')//ofw[@ofk = $k or @ofk = 'k9'])
};

declare %private function orf:function-body-uses-index-f($k) {
    collection('/db/of-range')//ofw[@ofk = $k or @ofk = 'k9']
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function orf:function-body-uses-index() {
    count(orf:function-body-uses-index-f('k7'))
};

(: not rewritten: the union would give each condition its own positions, or a number is a position of its own :)
declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function orf:position-does-not-use-index() {
    count(collection('/db/of-range')//ofw[position() = 1 or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function orf:number-does-not-use-index() {
    count(collection('/db/of-range')//ofw[1 or @ofk = 'k9'])
};

declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function orf:second-predicate-does-not-use-index() {
    count(collection('/db/of-range')//ofw[@ofk = 'k7' or @ofk = 'k9'][1])
};

(: the answers, with the optimizer and without it (the unoptimized suite runs this file too) :)
declare %test:assertEquals(2) function orf:attributes-answer() {
    util:eval("count(" || $orf:SRC || "[@ofk = 'k7' or @ofk = 'k9'])")
};

(: an item that both conditions find is in the answer once :)
declare %test:assertEquals("k7") function orf:both-conditions-answer() {
    util:eval("string-join(" || $orf:SRC || "[@ofk = 'k7' or ofid = 'id-7']/@ofk, ' ')")
};

(: document order, not the order of the conditions, within a document and across two. The order of two documents is
 : the database's and changes with the other files of the suite, so an answer across documents is checked as its sorted
 : values and whether it is in document order :)
declare %private function orf:sorted-in-order($items as element()*) as xs:string {
    string-join(sort($items/@ofk ! string()), ' ') || ' '
        || (every $i in 1 to count($items) satisfies $items[$i] is ($items/.)[$i])
};

declare %test:assertEquals("k2 k9") function orf:order-in-a-document-answer() {
    util:eval("string-join(" || $orf:SRC || "[@ofk = 'k9' or @ofk = 'k2']/@ofk, ' ')")
};

declare %test:assertEquals("j1 k1 true") function orf:order-across-documents-answer() {
    orf:sorted-in-order(util:eval($orf:SRC || "[@ofk = 'j1' or @ofk = 'k1']"))
};

declare %test:assertEquals("j2 k3 k5 true") function orf:three-conditions-answer() {
    orf:sorted-in-order(util:eval($orf:SRC || "[@ofk = 'k3' or ofid = 'id-5' or matches(@ofk, '^j2$')]"))
};

declare %test:assertEquals(4) function orf:step-in-the-middle-answer() {
    util:eval("count(" || $orf:SRC || "[@ofk = 'k7' or @ofk = 'k9']/ofid)")
};

declare %test:assertEquals("k7 k9") function orf:function-body-answer() {
    util:eval("declare function local:f($k) { " || $orf:SRC || "[@ofk = $k or @ofk = 'k9'] }; string-join(local:f('k7')/@ofk, ' ')")
};

declare %test:assertEquals(2) function orf:and-inside-answer() {
    util:eval("count(" || $orf:SRC || "[(@ofk = 'k7' and ofid = 'id-7') or @ofk = 'k9'])")
};

(: the first of the items the or finds, per parent: not the first that each condition finds :)
declare %test:assertEquals("k7") function orf:second-predicate-answer() {
    util:eval("string-join(" || $orf:SRC || "[@ofk = 'k7' or @ofk = 'k9'][1]/@ofk, ' ')")
};

declare %test:assertEquals("k1") function orf:position-first-answer() {
    util:eval("string-join(" || $orf:SRC || "[1][@ofk = 'k1' or @ofk = 'j3' or @ofk = 'k9']/@ofk, ' ')")
};

declare %test:assertEquals("j2 k2 k9 true") function orf:position-answer() {
    orf:sorted-in-order(util:eval($orf:SRC || "[position() = 2 or @ofk = 'k9']"))
};

declare %test:assertEquals("j5 k1 k20 true") function orf:last-answer() {
    orf:sorted-in-order(util:eval($orf:SRC || "[position() = last() or @ofk = 'k1']"))
};

(: a number is true and keeps every item, in an or :)
declare %test:assertEquals(25) function orf:number-answer() {
    util:eval("count(" || $orf:SRC || "[1 or @ofk = 'k9'])")
};

declare %test:assertEquals(25) function orf:path-condition-answer() {
    util:eval("count(" || $orf:SRC || "[ofid or @ofk = 'k9'])")
};

declare %test:assertEquals(2) function orf:context-item-answer() {
    util:eval("count(collection('/db/of-range')//ofid[. = 'id-3' or . = 'id-4'])")
};

declare %test:assertEquals(1) function orf:condition-without-index-answer() {
    util:eval("count(" || $orf:SRC || "[@ofk = 'k7' or @none = 'x'])")
};

declare %test:assertEquals(0) function orf:no-match-answer() {
    util:eval("count(" || $orf:SRC || "[@ofk = 'none' or ofid = 'none'])")
};

(: in a collection without the index, and over nodes in memory :)
declare %test:assertEquals("k1 k2") function orf:no-index-answer() {
    util:eval("string-join(collection('/db/of-bare')//ofw[@ofk = 'k2' or @ofk = 'k1']/@ofk, ' ')")
};

declare %test:assertEquals("a c") function orf:in-memory-answer() {
    util:eval("string-join(<r><w k='a'/><w k='b'/><w k='c'/></r>/w[@k = 'c' or @k = 'a']/@k, ' ')")
};
