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
 : The quantified spelling of a match, some $s in PATH satisfies matches($s, 'pattern'), is answered by the index like the
 : predicate it stands for, PATH[matches(., 'pattern')]. The optimizer moves the call into a predicate of the last step of
 : the path only where that gives the same items; every other shape is evaluated as written, and the answers below pin both
 : kinds (every, a larger condition, a pattern that reads the bound variable or the focus, a path that is not a step, a
 : call that is not a boolean).
 :
 : The answers are evaluated with util:eval, a query compiled like a user's. The index use is read with %test:stats,
 : the trace of the test's own query: the files of the suite run at the same time, and the database's trace would
 : show their index uses too, or lose this one when another file clears it.
 :)
module namespace qf="http://exist-db.org/xquery/range/quantified-filter/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $qf:C := "/db/qf-range";
declare variable $qf:BARE := "/db/qf-bare";

declare variable $qf:CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><range>
            <create qname="@qfk" type="xs:string"/>
            <create qname="qfid" type="xs:string"/>
        </range></index>
    </collection>;

declare
    %test:setUp
function qf:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "qf-range"),
    xmldb:store("/db/system/config/db/qf-range", "collection.xconf", $qf:CONFIG),
    xmldb:create-collection("/db", "qf-range"),
    xmldb:store($qf:C, "d1.xml", <doc>{for $i in 1 to 20 return <qfw qfk="k{$i}"><qfid>id-{$i}</qfid><qfid>ID-X{$i}</qfid></qfw>}</doc>),
    xmldb:store($qf:C, "d2.xml", <doc>{for $i in 1 to 5 return <qfw qfk="j{$i}"><qfid>jd-{$i}</qfid></qfw>}</doc>),
    xmldb:create-collection("/db", "qf-bare"),
    xmldb:store($qf:BARE, "b.xml", <doc>{for $i in 1 to 3 return <qfw qfk="k{$i}"><qfid>id-{$i}</qfid></qfw>}</doc>)
};

declare
    %test:tearDown
function qf:teardown() {
    xmldb:remove($qf:C),
    xmldb:remove($qf:BARE),
    xmldb:remove("/db/system/config/db/qf-range")
};

declare variable $qf:SRC := "collection('/db/qf-range')//qfw";

(: the index answers the quantified match :)
declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:child-uses-index() {
    count(collection('/db/qf-range')//qfw[some $s in qfid satisfies matches($s, '^id-7$')])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:attribute-uses-index() {
    count(collection('/db/qf-range')//qfw[some $s in @qfk satisfies matches($s, '^k7$')])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:flags-use-index() {
    count(collection('/db/qf-range')//qfw[some $s in qfid satisfies matches($s, '^id-7$', 'i')])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:variable-pattern-uses-index() {
    let $p := '^id-7$' return count(collection('/db/qf-range')//qfw[some $s in qfid satisfies matches($s, $p)])
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:descendant-uses-index() {
    collection("/db/qf-range")//doc[some $s in .//qfid satisfies matches($s, "^id-7$")]
};

(: not rewritten: every needs the items that do not match :)
declare
    %test:stats
    %test:assertXPath("not($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function qf:every-does-not-use-index() {
    count(collection('/db/qf-range')//qfw[every $s in qfid satisfies matches($s, '^id-7$')])
};

declare %test:assertEquals(1) function qf:child-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, '^id-7$')])")
};

declare %test:assertEquals("k7") function qf:attribute-answer() {
    util:eval($qf:SRC || "[some $s in @qfk satisfies matches($s, '^k7$')]/@qfk/string()")
};

(: the first value of an item that has two of them is not the only one asked :)
declare %test:assertEquals("k7") function qf:second-value-answer() {
    util:eval($qf:SRC || "[some $s in qfid satisfies matches($s, '^ID-X7$')]/@qfk/string()")
};

declare %test:assertEquals(1) function qf:flags-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, '^ID-7$', 'i')])")
};

declare %test:assertEquals(0) function qf:no-match-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, '^none$')])")
};

declare %test:assertEquals(1) function qf:variable-pattern-answer() {
    util:eval("let $p := '^id-7$' return count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, $p)])")
};

(: a path of two steps, in a collection without the index, and over nodes in memory :)
declare %test:assertEquals("k2") function qf:no-index-answer() {
    util:eval("collection('/db/qf-bare')//qfw[some $s in qfid satisfies matches($s, '^id-2$')]/@qfk/string()")
};

declare %test:assertEquals("b") function qf:in-memory-answer() {
    util:eval("<r><w k='a'><v>x</v></w><w k='b'><v>y</v></w></r>/w[some $s in v satisfies matches($s, '^y$')]/@k/string()")
};

declare %test:assertEquals("k7") function qf:two-step-path-answer() {
    util:eval("collection('/db/qf-range')//doc[some $s in qfw/qfid satisfies matches($s, '^id-7$')]/qfw[@qfk = 'k7']/@qfk/string()")
};

(: the path has a predicate of its own: the match is applied after it :)
declare %test:assertEquals(0) function qf:path-predicate-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid[1] satisfies matches($s, '^ID-X7$')])")
};

declare %test:assertEquals(1) function qf:path-positional-predicate-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid[1] satisfies matches($s, '^id-7$')])")
};

(: not rewritten: every is true for an item without the path, some is false :)
declare %test:assertEquals(5) function qf:every-answer() {
    util:eval("count(" || $qf:SRC || "[every $s in qfid satisfies matches($s, '^jd-')])")
};

(: not rewritten: a condition larger than the call; an item may qualify through the other branch :)
declare %test:assertEquals(2) function qf:larger-condition-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies (matches($s, '^id-7$') or matches($s, '^id-8$'))])")
};

(: not rewritten: the pattern is the item itself, which the predicate would read as the item of the predicate :)
declare %test:assertEquals(25) function qf:pattern-reads-variable-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, string($s))])")
};

(: not rewritten: the pattern is read in the focus of the item, which the predicate changes :)
declare %test:assertEquals(0) function qf:pattern-reads-focus-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, concat('^', @qfk, '$'))])")
};

(: not rewritten: a wildcard step loses the context of a document that is filtered, #799 :)
declare %test:assertEquals(1) function qf:document-answer() {
    util:eval("count(collection('/db/qf-range')[some $s in */*/qfid satisfies matches($s, '^jd-3$')])")
};

(: not rewritten: a wildcard names nothing that an index could be asked for :)
declare %test:assertEquals(1) function qf:wildcard-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in * satisfies matches($s, '^id-7$')])")
};

(: not rewritten: the pattern is the value a function makes from a variable, not the variable :)
declare %test:assertEquals(0) function qf:pattern-made-from-variable-answer() {
    util:eval("let $p := '^id-7$' return count(" || $qf:SRC || "[some $s in qfid satisfies matches($s, upper-case($p))])")
};

(: not rewritten: the index holds the item as it is stored, not the value a function makes from it :)
declare %test:assertEquals(0) function qf:item-value-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies matches(upper-case($s), '^id-7$')])")
};

(: not rewritten: the items are not nodes of a path, and a number in a predicate would be a position :)
declare %test:assertEquals(25) function qf:atomic-source-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in ('id-7') satisfies matches($s, 'id')])")
};

declare %test:assertEquals(1) function qf:function-source-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in data(qfid) satisfies matches($s, '^id-7$')])")
};

(: not rewritten: a call that is not a boolean is not a condition :)
declare %test:assertEquals(25) function qf:non-boolean-call-answer() {
    util:eval("count(" || $qf:SRC || "[some $s in qfid satisfies string-length($s)])")
};

(: the rewrite reaches a function body and a function item :)
declare %private function qf:function-body-uses-index-f($c as xs:string) {
    collection($c)//qfw[some $s in qfid satisfies matches($s, '^id-7$')]
};

declare
    %test:stats
    %test:assertXPath("$result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']")
function qf:function-body-uses-index() {
    count(qf:function-body-uses-index-f('/db/qf-range'))
};

declare %test:assertEquals(1) function qf:function-item-answer() {
    util:eval("declare function local:f($c as xs:string) { collection($c)//qfw[some $s in qfid satisfies matches($s, '^id-7$')] }; let $f := local:f#1 return count($f('/db/qf-range'))")
};

(: a quantified match inside a predicate of a for :)
declare %test:assertEquals("k7") function qf:for-answer() {
    util:eval("for $i in " || $qf:SRC || "[some $s in qfid satisfies matches($s, '^id-7$')] return $i/@qfk/string()")
};
