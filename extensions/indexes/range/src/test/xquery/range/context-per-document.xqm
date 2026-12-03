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
 : A range lookup that is pre-selected keeps only the hits below its context: a whole document, part of a document, or both
 : at once. Each query runs over the same data in a collection without an index and in one with a range index and has to
 : give the same answer; the route tests check that the index answered.
 :)
module namespace cpd="http://exist-db.org/xquery/range/context-per-document/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $cpd:COLLECTIONS := ("none", "range");

declare variable $cpd:CONF :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="@cpdd" type="xs:date"/>
                <create qname="@cpdn" type="xs:integer"/>
            </range>
        </index>
    </collection>;

(: item n has the date 2000-01-01 plus n days; a.xml holds 1 to 5, b.xml 6 to 10 :)
declare function cpd:doc($from as xs:integer, $to as xs:integer) as element(doc) {
    <doc>{ for $i in $from to $to return <item cpdn="{$i}" cpdd="{xs:date('2000-01-01') + xs:dayTimeDuration('P' || $i || 'D')}"/> }</doc>
};

declare
    %test:setUp
function cpd:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    for $c in $cpd:COLLECTIONS
    let $name := "cpd-" || $c
    return (
        xmldb:create-collection("/db", $name),
        if ($c = "none") then () else (
            xmldb:create-collection("/db/system/config/db", $name),
            xmldb:store("/db/system/config/db/" || $name, "collection.xconf", $cpd:CONF)
        ),
        xmldb:store("/db/" || $name, "a.xml", cpd:doc(1, 5)),
        xmldb:store("/db/" || $name, "b.xml", cpd:doc(6, 10)),
        xmldb:reindex("/db/" || $name)
    )
};

declare
    %test:tearDown
function cpd:tearDown() {
    for $c in $cpd:COLLECTIONS
    return (
        xmldb:remove("/db/cpd-" || $c),
        if ($c = "none") then () else xmldb:remove("/db/system/config/db/cpd-" || $c)
    )
};

(:~
 : The numbers the query finds, in ascending order: the order of documents is the order of their ids, which differs between runs.
 :)
declare function cpd:run($collection as xs:string, $query as xs:string) as xs:string {
    let $result := util:eval("declare variable $C := '" || $collection || "'; "
        || "try { string-join(for $x in (" || $query || ") order by xs:integer($x) return string($x), ',') } catch * { 'ERR ' || $err:code }")
    return if ($result = "") then "(none)" else $result
};

(:~
 : The answer both collections give, or both if they differ.
 :)
declare function cpd:same($query as xs:string) as xs:string {
    let $results := $cpd:COLLECTIONS ! cpd:run("/db/cpd-" || ., $query)
    return
        if (count(distinct-values($results)) = 1)
        then $results[1]
        else string-join(for $i in 1 to count($results) return $cpd:COLLECTIONS[$i] || ": " || $results[$i], " | ")
};

(: the context is the documents: every hit below them :)
declare %test:assertEquals("1,2,3,6,7,8") function cpd:whole-documents() {
    cpd:same("(collection($C)//item[@cpdd < xs:date('2000-01-05')], collection($C)//item[@cpdd >= xs:date('2000-01-07')][@cpdd < xs:date('2000-01-10')])/@cpdn")
};

(: the context is some elements of the documents: only the hits below them :)
declare %test:assertEquals("2,3,4") function cpd:part-of-the-documents() {
    cpd:same("collection($C)//item[@cpdn >= 2][@cpdn <= 7]/@cpdd[. < xs:date('2000-01-06')]/../@cpdn")
};

(: the context is a whole document and some elements of another :)
declare %test:assertEquals("1,2,3,4,5,6") function cpd:whole-and-part() {
    cpd:same("let $ctx := (doc($C || '/a.xml'), doc($C || '/b.xml')//item[@cpdn <= 7]) return $ctx//@cpdd[. < xs:date('2000-01-08')]/../@cpdn")
};

(: the context is elements of one document only: nothing from the other :)
declare %test:assertEquals("6") function cpd:part-of-one-document() {
    cpd:same("let $ctx := doc($C || '/b.xml')//item[@cpdn <= 7] return $ctx//@cpdd[. < xs:date('2000-01-08')]/../@cpdn")
};

(: the index answers: each route on a direct body :)

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function cpd:range-answers-for-whole-documents() {
    collection("/db/cpd-range")//item[@cpdd < xs:date("2000-01-05")]/@cpdn/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function cpd:range-answers-for-part-of-the-documents() {
    collection("/db/cpd-range")//item[@cpdn >= 2][@cpdn <= 7]/@cpdd[. < xs:date("2000-01-06")]/../@cpdn/string()
};
