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
 : A string key on a typed range index compares the text as written, not the typed value (plan decision 32): the index
 : keeps that text beside the typed value and answers the comparison from it. Each query runs over the same data in a
 : collection without an index, in one with typed range indexes and in one with typed range fields, and has to give
 : the same answer; the route tests
 : check that the index answered.
 :)
module namespace rtk="http://exist-db.org/xquery/range/raw-text-key/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

declare variable $rtk:COLLECTIONS := ("none", "range", "fields");

declare variable $rtk:CONF :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="rd" type="xs:date"/>
                <create qname="rdt" type="xs:date" whitespace="trim"/>
                <create qname="ri" type="xs:integer"/>
            </range>
        </index>
    </collection>;

declare variable $rtk:FIELDS_CONF :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="r">
                    <field name="frd" match="rd" type="xs:date"/>
                    <field name="frdt" match="rdt" type="xs:date" whitespace="trim"/>
                    <field name="fri" match="ri" type="xs:integer"/>
                </create>
            </range>
        </index>
    </collection>;

(: r1 and r2 hold the same date to the index; r3 has a leading space; r4 is no date; the trimmed index holds r1 and r2 as one date :)
declare variable $rtk:XML :=
    <t>
        <r id="r1"><rd>2000-01-05</rd><rdt> 2000-01-05</rdt><ri>02</ri></r>
        <r id="r2"><rd>2000-01-05Z</rd><rdt>2000-01-05</rdt><ri>2</ri></r>
        <r id="r3"><rd> 2000-01-05</rd><rdt>2000-01-06</rdt><ri>3</ri></r>
        <r id="r4"><rd>2000-1-5</rd><rdt>2000-1-5</rdt><ri>x</ri></r>
        <r id="r5"><rd>2000-01-06</rd><rdt>2000-01-07</rdt><ri>5</ri></r>
    </t>;

declare
    %test:setUp
function rtk:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    for $c in $rtk:COLLECTIONS
    let $name := "rtk-" || $c
    return (
        xmldb:create-collection("/db", $name),
        if ($c = "none") then () else (
            xmldb:create-collection("/db/system/config/db", $name),
            xmldb:store("/db/system/config/db/" || $name, "collection.xconf", if ($c = "range") then $rtk:CONF else $rtk:FIELDS_CONF)
        ),
        xmldb:store("/db/" || $name, "t.xml", $rtk:XML),
        xmldb:reindex("/db/" || $name)
    )
};

declare
    %test:tearDown
function rtk:tearDown() {
    for $c in $rtk:COLLECTIONS
    return (
        xmldb:remove("/db/rtk-" || $c),
        if ($c = "none") then () else xmldb:remove("/db/system/config/db/rtk-" || $c)
    )
};

declare function rtk:run($collection as xs:string, $predicate as xs:string) as xs:string {
    let $result := util:eval(
        "declare variable $node := <k>2000-01-05</k>; "
        || "try { string-join(collection('" || $collection || "')//r[" || $predicate || "]/@id/string(), ',') } "
        || "catch * { 'ERR ' || $err:code }")
    return if ($result = "") then "(none)" else $result
};

(:~
 : The answer both collections give, or both if they differ.
 :)
declare function rtk:same($predicate as xs:string) as xs:string {
    let $results := $rtk:COLLECTIONS ! rtk:run("/db/rtk-" || ., $predicate)
    return
        if (count(distinct-values($results)) = 1)
        then $results[1]
        else string-join(for $i in 1 to count($results) return $rtk:COLLECTIONS[$i] || ": " || $results[$i], " | ")
};

(: the text as written, not the date: 2000-01-05Z and " 2000-01-05" are the same date, other texts :)

declare %test:assertEquals("r1") function rtk:date-equal-text() { rtk:same("rd = '2000-01-05'") };
declare %test:assertEquals("r1") function rtk:date-value-equal-text() { rtk:same("rd eq '2000-01-05'") };
declare %test:assertEquals("r2") function rtk:date-timezone-is-text() { rtk:same("rd = '2000-01-05Z'") };
declare %test:assertEquals("r3") function rtk:date-leading-space-is-text() { rtk:same("rd = ' 2000-01-05'") };
declare %test:assertEquals("r2") function rtk:trimmed-index-compares-the-untrimmed-text() { rtk:same("rdt = '2000-01-05'") };
declare %test:assertEquals("r4") function rtk:text-that-is-no-date() { rtk:same("rd = '2000-1-5'") };
declare %test:assertEquals("r1,r5") function rtk:date-two-keys() { rtk:same("rd = ('2000-01-05', '2000-01-06')") };
declare %test:assertEquals("r1") function rtk:date-untyped-key() { rtk:same("rd = $node") };

(: the integer index: "02" and "2" are one number, two texts :)

declare %test:assertEquals("r1") function rtk:integer-leading-zero-is-text() { rtk:same("ri = '02'") };
declare %test:assertEquals("r2") function rtk:integer-text() { rtk:same("ri = '2'") };
declare %test:assertEquals("(none)") function rtk:integer-decimal-text() { rtk:same("ri = '2.0'") };
declare %test:assertEquals("r4") function rtk:integer-text-that-is-no-number() { rtk:same("ri = 'x'") };

(: the other operators compare the text by codepoint :)

declare %test:assertEquals("r2,r3,r4,r5") function rtk:date-not-equal-text() { rtk:same("rd != '2000-01-05'") };
declare %test:assertEquals("r1,r2,r3") function rtk:date-less-than-text() { rtk:same("rd < '2000-01-06'") };
declare %test:assertEquals("r1,r2,r3,r5") function rtk:date-less-or-equal-text() { rtk:same("rd <= '2000-01-06'") };
declare %test:assertEquals("r2,r4,r5") function rtk:date-greater-than-text() { rtk:same("rd > '2000-01-05'") };
declare %test:assertEquals("r1,r2,r4,r5") function rtk:date-greater-or-equal-text() { rtk:same("rd >= '2000-01-05'") };
declare %test:assertEquals("r1,r2,r4,r5") function rtk:date-starts-with-text() { rtk:same("starts-with(rd, '2000')") };
declare %test:assertEquals("r2") function rtk:date-contains-text() { rtk:same("contains(rd, 'Z')") };
declare %test:assertEquals("r4") function rtk:date-ends-with-text() { rtk:same("ends-with(rd, '-5')") };

(: under a collation other than codepoint a text equal by the collation need not be equal as text :)

declare %test:assertEquals("r1") function rtk:date-text-under-default-collation() {
    string-join(util:eval("declare default collation 'http://www.w3.org/2013/collation/UCA?lang=en;strength=primary'; "
        || "collection('/db/rtk-range')//r[rd = '2000-01-05']/@id/string()"), ",")
};

(: the index answers: each route on a direct body; a field is asked through a field lookup :)

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-a-string-key-on-a-date() {
    collection("/db/rtk-range")//r[rd = "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-a-value-comparison-on-a-date() {
    collection("/db/rtk-range")//r[rd eq "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-a-text-that-is-no-date() {
    collection("/db/rtk-range")//r[rd = "2000-1-5"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-a-string-key-on-an-integer() {
    collection("/db/rtk-range")//r[ri = "2.0"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-not-equal-text() {
    collection("/db/rtk-range")//r[rd != "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-less-than-text() {
    collection("/db/rtk-range")//r[rd < "2000-01-06"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-starts-with-text() {
    collection("/db/rtk-range")//r[starts-with(rd, "2000")]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-contains-text() {
    collection("/db/rtk-range")//r[contains(rd, "Z")]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-answers-the-untrimmed-text() {
    collection("/db/rtk-range")//r[rdt = "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])")
function rtk:range-steps-aside-under-a-collation() {
    collection("/db/rtk-range")//r[starts-with(rd, "2000", "http://www.w3.org/2013/collation/UCA?lang=en;strength=primary")]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'])")
function rtk:field-answers-a-string-key-on-a-date() {
    collection("/db/rtk-fields")//r[rd = "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'])")
function rtk:field-answers-a-text-that-is-no-date() {
    collection("/db/rtk-fields")//r[rd = "2000-1-5"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'])")
function rtk:field-answers-the-untrimmed-text() {
    collection("/db/rtk-fields")//r[rdt = "2000-01-05"]/@id/string()
};

declare
    %test:stats
    %test:assertXPath("exists($result//stats:index[@type eq 'new-range'])")
function rtk:field-answers-starts-with-text() {
    collection("/db/rtk-fields")//r[starts-with(rd, "2000")]/@id/string()
};
