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

(:~
 : A predicate answers the same over a stored document as over the same nodes in memory, also where one node is a
 : context node more than once.
 :)
module namespace t = "http://exist-db.org/xquery/test/predicate-context";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

declare variable $t:XML := document {
    <doc><div n="outer"><head>x</head><div n="inner"><head>x</head><p>y</p><p>z</p></div><p>y</p></div><div n="last"><p>z</p></div></doc>
};

(: the only p is below both div :)
declare variable $t:ONE-P := document {
    <doc><div n="outer"><head>x</head><div n="inner"><head>x</head><p k="1">y</p></div></div></doc>
};

(: twice as many nested div: more than LocationStep looks up in the structural index one by one :)
declare variable $t:PAIRS := 5001;

(: a document with more than one child :)
declare variable $t:WITH-PI := document {
    <?before x?>, <doc><div n="outer"><div n="inner"><p k="1">y</p></div></div></doc>
};

(: div that are the children of one element, so that a position counts the same in a step and in a filter :)
declare variable $t:SIBLINGS := document {
    <doc><div n="1"><head>x</head><p xml:id="a">y</p></div><div n="2"><p xml:id="b">z</p></div><div n="3"><head>x</head></div></doc>
};

declare variable $t:COLLECTION := "/db/test-predicate-context";

declare
    %test:setUp
function t:setup() {
    xmldb:create-collection("/db", "test-predicate-context"),
    xmldb:store($t:COLLECTION, "test.xml", $t:XML),
    xmldb:store($t:COLLECTION, "one-p.xml", $t:ONE-P),
    xmldb:store($t:COLLECTION, "with-pi.xml", $t:WITH-PI),
    xmldb:store($t:COLLECTION, "siblings.xml", $t:SIBLINGS),
    xmldb:store($t:COLLECTION, "many.xml", document {
        <doc>{
            for $i in 1 to $t:PAIRS
            return <div n="outer"><div n="inner"><p k="1">y</p></div></div>
        }</doc>
    })
};

declare
    %test:tearDown
function t:tear-down() {
    xmldb:remove($t:COLLECTION)
};

(: empty when the stored document and the one in memory give the same answer, else both answers :)
declare %private function t:difference($query as function(*)) {
    let $stored := string-join($query(doc($t:COLLECTION || "/test.xml")) ! string(), " ")
    let $memory := string-join($query($t:XML) ! string(), " ")
    return
        if ($stored eq $memory) then () else "stored: " || $stored || " | memory: " || $memory
};

declare
    %test:assertEmpty
function t:nested-predicate() {
    t:difference(function($d) { $d//div[.//p[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:child-predicate() {
    t:difference(function($d) { $d//div[p[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:two-predicates() {
    t:difference(function($d) { $d//div[p[. = "z"]][head]/@n })
};

declare
    %test:assertEmpty
function t:step-after() {
    t:difference(function($d) { $d//div[.//p[. = "z"]]/head })
};

declare
    %test:assertEmpty
function t:and() {
    t:difference(function($d) { $d//div[p[. = "y"] and p[. = "z"]]/@n })
};

declare
    %test:assertEmpty
function t:doubly-nested() {
    t:difference(function($d) { $d//div[.//div[.//p[. = "y"]]]/@n })
};

declare
    %test:assertEmpty
function t:parent-in-predicate() {
    t:difference(function($d) { $d//p[..[@n = "inner"]] })
};

declare
    %test:assertEmpty
function t:ancestor-in-predicate() {
    t:difference(function($d) { $d//p[ancestor::div[head = "x"]] })
};

declare
    %test:assertEmpty
function t:not() {
    t:difference(function($d) { $d//div[not(.//p[. = "z"])]/@n })
};

declare
    %test:assertEmpty
function t:or() {
    t:difference(function($d) { $d//div[.//p[. = "y"] or head[. = "x"]]/@n })
};

declare
    %test:assertEmpty
function t:sibling() {
    t:difference(function($d) { $d//div[.//p[. = "y"]/following-sibling::p]/@n })
};

declare
    %test:assertEmpty
function t:predicate-twice() {
    t:difference(function($d) { $d//div[.//p[. = "y"]][.//p[. = "z"]]/@n })
};

declare
    %test:assertEmpty
function t:count() {
    t:difference(function($d) { $d//div[count(.//p[. = "y"]) > 1]/@n })
};

declare
    %test:assertEmpty
function t:back-up() {
    t:difference(function($d) { $d//div[.//p[. = "y"]/../@n = "inner"]/@n })
};

declare
    %test:assertEmpty
function t:variable() {
    t:difference(function($d) { let $v := $d//div return ($v[.//p[. = "y"]]/@n, $v[p[. = "z"]]/@n, $v/@n) })
};

declare
    %test:assertEmpty
function t:variable-twice() {
    t:difference(function($d) { let $v := $d//div return ($v[.//p[. = "y"]][.//p[. = "y"]]/@n, $v[p]/p) })
};

declare
    %test:assertEmpty
function t:wildcard() {
    t:difference(function($d) { $d//*[*[. = "y"]]/@n })
};

declare
    %test:assertEmpty
function t:wildcard-self() {
    t:difference(function($d) { $d//div[*[.]]/@n })
};

(: a where clause runs on everything its variable is bound to: a path from that variable is found from there :)
declare
    %test:assertEmpty
function t:where-clause-over-a-variable() {
    t:difference(function($d) {
        (
            count(for $p in $d//p where $p/text() eq "x" return $p),
            count(for $v in $d//div where $v/@n eq "1" return $v),
            count(for $p in $d//p where $p/text() = "x" return $p),
            count(for $p in $d//p where not($p/text() = "x") return $p),
            count(for $v in $d//div where not($v/head) return $v)
        )
    })
};

(: the answers over the stored document and over the nodes in memory :)
declare %private function t:both($query as function(*)) {
    string-join($query(doc($t:COLLECTION || "/test.xml")) ! string(), " "),
    string-join($query($t:XML) ! string(), " ")
};

(: a let clause binds a variable and leaves the focus alone: a predicate reads each item through it :)
declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-a-child() {
    t:both(function($d) { $d//div[let $v := 1 return head]/@n })
};

declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-a-path-from-the-item() {
    t:both(function($d) { $d//div[let $v := 1 return ./head]/@n })
};

declare
    %test:assertEquals("div", "div")
function t:let-returns-an-attribute() {
    t:both(function($d) { $d/doc/div/*[let $v := 1 return @n]/local-name() })
};

declare
    %test:assertEquals("inner last", "inner last")
function t:let-binds-a-search-key() {
    t:both(function($d) { $d//div[let $v := "z" return p = $v]/@n })
};

declare
    %test:assertEquals("outer inner", "outer inner")
function t:let-returns-its-variable() {
    t:both(function($d) { $d//div[let $v := head return $v]/@n })
};

(: the queries whose answer over a stored document differs from the one over the same nodes in memory :)
declare %private function t:differences($name as xs:string, $memory as document-node(), $queries as map(*)) {
    let $stored := doc($t:COLLECTION || "/" || $name)
    for $label in map:keys($queries)
    let $query := $queries($label)
    let $answers := ($stored, $memory) ! string-join($query(.) ! string(), " ")
    order by $label
    return
        if ($answers[1] eq $answers[2]) then () else $label || ": stored " || $answers[1] || " | memory " || $answers[2]
};

(: predicates that find a node through more than one of the nested context nodes :)
declare variable $t:NESTED-CONTEXT := map {
    "path": function($d) { $d//div[.//p]/@n },
    "descendant": function($d) { $d//div[descendant::p]/@n },
    "comparison": function($d) { $d//div[.//p = "y"]/@n },
    "value-comparison": function($d) { $d//div[(.//p)[1] eq "y"]/@n },
    "attribute": function($d) { $d//div[.//@n]/@n },
    "attribute-of-step": function($d) { $d//div[.//p/@k]/@n },
    "attribute-comparison": function($d) { $d//div[.//p/@k = "1"]/@n },
    "wildcard": function($d) { $d//div[.//*]/@n },
    "text": function($d) { $d//div[.//text()]/@n },
    "text-of-step": function($d) { $d//div[.//p/text()]/@n },
    "and": function($d) { $d//div[.//p and head]/@n },
    "or": function($d) { $d//div[.//p or foo]/@n },
    "not": function($d) { $d//div[not(.//p)]/@n },
    "then-another": function($d) { $d//div[.//p][head]/@n },
    "contains": function($d) { $d//div[contains((.//p)[1], "y")]/@n },
    "back-up": function($d) { $d//div[.//p/ancestor::div]/@n },
    "variable": function($d) { let $v := $d//div return $v[.//p]/@n },
    "nested-comparison": function($d) { $d//div[.//p[. = "y"]]/@n },
    "nested-attribute": function($d) { $d//div[.//p[@k]]/@n },
    "nested-twice": function($d) { $d//div[.//div[.//p[. = "y"]]]/@n },
    "nested-then-self": function($d) { $d//*[.//p[. = "y"]]/local-name() },
    "descendant-or-self": function($d) { $d//div[descendant-or-self::div/p]/@n },
    "following": function($d) { $d//*[following::p]/local-name() },
    "preceding": function($d) { $d//*[preceding::head]/local-name() },
    "following-sibling": function($d) { $d//*[following-sibling::div]/local-name() },
    "preceding-sibling": function($d) { $d//*[preceding-sibling::head]/local-name() },
    "ancestor": function($d) { $d//*[ancestor::div]/local-name() },
    "two-steps": function($d) { $d//div[.//div//p]/@n }
};

declare
    %test:assertEmpty
function t:nested-context-one-hit() {
    t:differences("one-p.xml", $t:ONE-P, $t:NESTED-CONTEXT)
};

declare
    %test:assertEmpty
function t:nested-context-more-hits() {
    t:differences("test.xml", $t:XML, $t:NESTED-CONTEXT)
};

(: a path that reaches a node from more than one context node returns it once, see issue 7232 :)
declare variable $t:NESTED-STEPS := map {
    "attribute": function($d) { $d//div//@n },
    "element": function($d) { $d//div//p },
    "wildcard": function($d) { $d//div//*/local-name() },
    "text": function($d) { $d//div//text() },
    "parent": function($d) { $d//head/..//@n },
    "count": function($d) { count($d//head/..//p) },
    "count-descendant": function($d) { count($d//head/../descendant::p) },
    "count-attributes": function($d) { count($d//div//@n) },
    "count-or-self": function($d) { count($d//div/descendant-or-self::div) },
    "exactly-one": function($d) { count($d//head/..//p[1]) }
};

declare
    %test:assertEmpty
function t:nested-steps-one-hit() {
    t:differences("one-p.xml", $t:ONE-P, $t:NESTED-STEPS)
};

declare
    %test:assertEmpty
function t:nested-steps-more-hits() {
    t:differences("test.xml", $t:XML, $t:NESTED-STEPS)
};

(: as many of the outer div as of the inner ones, also where the step reads the index once for all context nodes :)
declare %private function t:outer-and-inner($divs as element(div)*) {
    count($divs[@n eq "outer"]), count($divs[@n eq "inner"])
};

declare
    %test:assertEquals(5001, 5001)
function t:many-path() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[.//p])
};

declare
    %test:assertEquals(5001, 5001)
function t:many-comparison() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[.//p = "y"])
};

declare
    %test:assertEquals(5001, 5001)
function t:many-nested-predicate() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[.//p[. = "y"]])
};

declare
    %test:assertEquals(5001, 5001)
function t:many-descendant-or-self() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[descendant-or-self::div/p])
};

declare
    %test:assertEquals(5001, 5001)
function t:many-attributes() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[.//@k])
};

(: the inner step hands on the context of the predicate around it :)
declare
    %test:assertEquals(5001, 0)
function t:many-two-steps() {
    t:outer-and-inner(doc($t:COLLECTION || "/many.xml")//div[.//div//p])
};

(: predicates that filter a document, and steps that select the context node itself, see issue 799.
 : A leading slash is evaluated with util:eval: the parser refuses it in the body of a function. :)
declare variable $t:DOCUMENT-CONTEXT := map {
    "wildcard": function($d) { count($d[*]) },
    "any-node": function($d) { count($d[node()]) },
    "wildcard-comparison": function($d) { count($d[* = "y"]) },
    "nested-wildcard": function($d) { count($d[*[. = "y"]]) },
    "nested-wildcard-miss": function($d) { count($d[*[. = "none"]]) },
    "wildcards": function($d) { count($d[*/*/*]) },
    "wildcard-then-name": function($d) { count($d[*/div]) },
    "wildcard-then-descendant": function($d) { count($d[*//p]) },
    "wildcard-position": function($d) { count($d[*[1]]) },
    "wildcard-and": function($d) { count($d[* and */div]) },
    "wildcard-not": function($d) { count($d[not(*)]) },
    "wildcard-map": function($d) { count($d[* ! div]) },
    "wildcard-parent": function($d) { count($d[*/..]) },
    "processing-instruction": function($d) { count($d[processing-instruction()]) },
    "descendant-wildcard": function($d) { count($d[descendant::*[. = "y"]]) },
    "descendant-wildcard-step": function($d) { count($d[descendant::*/p]) },
    "descendant-node": function($d) { count($d[descendant::node()]) },
    "descendant-or-self-node": function($d) { count($d[descendant-or-self::node()/p]) },
    "descendant-or-self-of-element": function($d) { $d//div[descendant-or-self::node()/p = "y"]/@n },
    "self-wildcard": function($d) { count($d[self::node()/*]) },
    "leading-slash": function($d) { util:eval("count($d[/])") },
    "leading-slashes": function($d) { util:eval("count($d[//p])") },
    "map-to-slash": function($d) { util:eval("count($d[doc ! /])") },
    "root": function($d) { count($d[root()]) },
    "root-of-self": function($d) { count($d[./root()]) },
    "root-of-step": function($d) { count($d[doc/root()]) },
    "root-of-step-argument": function($d) { count($d[doc/root(.)]) },
    "root-of-wildcard": function($d) { count($d[*/root()]) },
    "root-then-step": function($d) { count($d[doc/root()/doc]) },
    "root-of-element": function($d) { $d//div[p/root()]/@n }
};

declare
    %test:assertEmpty
function t:document-context-one-child() {
    t:differences("test.xml", $t:XML, $t:DOCUMENT-CONTEXT)
};

declare
    %test:assertEmpty
function t:document-context-more-children() {
    t:differences("with-pi.xml", $t:WITH-PI, $t:DOCUMENT-CONTEXT)
};

(: each document is filtered by its own nodes :)
declare
    %test:assertEquals(5, 1)
function t:document-context-of-a-collection() {
    count(collection($t:COLLECTION)[*[.//p]]), count(collection($t:COLLECTION)[processing-instruction()])
};

(: what a path in a predicate can end in, or go through :)
declare variable $t:PATHS-IN-PREDICATE := (
    'p/id("a")',
    'p/id("none")',
    'p/util:node-by-id(., "1.1")',
    'p/$head',
    'p/$none',
    'p/root()',
    'p/root(.)',
    'p/root()/doc',
    'p/string()',
    'p/data(.)',
    'p/count(../head)',
    'p/position()',
    'p/(. = "y")',
    'p/../head',
    'p[. = "y"]/..',
    '../div/p[. = "y"]',
    'head/following-sibling::p[. = "y"]',
    'p/(self::p[. = "y"], ../head)'
);

(: the div that a predicate keeps: as the predicate of a step, of an expression in parentheses and of a variable :)
declare %private function t:kept($d as document-node(), $predicate as xs:string) as xs:string+ {
    let $head := $d//head
    let $none := $d//none
    let $divs := $d/doc/div
    for $filtered in ("$d/doc/div", "($d/doc/div)", "$divs")
    return
        try {
            string-join(util:eval($filtered || "[" || $predicate || "]/@n/string()"), " ")
        } catch * {
            string($err:code)
        }
};

(: a predicate keeps the same items whatever it filters, in the database and in memory :)
declare
    %test:assertEmpty
function t:path-in-predicate() {
    for $predicate in $t:PATHS-IN-PREDICATE
    let $answers := (t:kept(doc($t:COLLECTION || "/siblings.xml"), $predicate), t:kept($t:SIBLINGS, $predicate))
    return
        if (count(distinct-values($answers)) eq 1) then ()
        else "[" || $predicate || "]: stored " || string-join($answers[position() le 3], " | ") || " || memory "
            || string-join($answers[position() gt 3], " | ")
};
