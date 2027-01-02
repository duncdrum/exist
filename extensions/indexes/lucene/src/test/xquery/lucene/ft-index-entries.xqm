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
 : XQSuite tests for ft:index and ft:search on binary/non-XML data.
 : Consolidates binary.xql, plain-store.xql, plain-ft-functions.xql.
 : Note: this suite does not test Lucene binary fields.
 :)
module namespace fie="http://exist-db.org/xquery/lucene/ft-index-entries/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";

(:~ What becomes of the entries ft:index makes, for a text file and for an XML document. :)
declare variable $fie:ROOT := "/db/ft-index-entries";
declare variable $fie:CONFIG_ROOT := "/db/system/config/db/ft-index-entries";

declare variable $fie:XCONF :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index><lucene><text qname="p"/></lucene></index>
    </collection>;

declare
    %test:setUp
function fie:setup() {
    xmldb:create-collection("/db", "ft-index-entries"),
    xmldb:create-collection("/db/system/config/db", "ft-index-entries")
};

declare
    %test:tearDown
function fie:tear-down() {
    xmldb:remove($fie:ROOT),
    xmldb:remove($fie:CONFIG_ROOT)
};

(:~ A collection of its own for each test: a text file and an XML document, each with an entry. :)
declare %private function fie:collection($name as xs:string) as xs:string {
    let $collection := xmldb:create-collection($fie:ROOT, $name)
    let $_ := xmldb:store(xmldb:create-collection($fie:CONFIG_ROOT, $name), "collection.xconf", $fie:XCONF)
    let $_ := xmldb:store($collection, "text.txt", "stored", "text/plain")
    let $_ := xmldb:store($collection, "doc.xml", <r><p>stored</p></r>)
    let $_ := ($collection || "/text.txt", $collection || "/doc.xml") ! ft:index(., fie:entry("alpha"))
    return $collection
};

declare %private function fie:entry($text as xs:string) as element(doc) {
    <doc><field name="fie-text" store="yes">{ $text }</field></doc>
};

(:~ The names of the documents that a search finds, one for each entry. :)
declare %private function fie:found($collection as xs:string, $word as xs:string) as xs:string {
    string-join(
        sort(ft:search($collection || "/", "fie-text:" || $word)/search/@uri ! substring-after(., $collection || "/")),
        " ")
};

declare
    %test:assertEquals("doc.xml text.txt text.txt", "text.txt", "alpha")
function fie:second-call-adds-an-entry() {
    let $collection := fie:collection("second-call")
    let $_ := ft:index($collection || "/text.txt", fie:entry("alpha beta"))
    return (
        fie:found($collection, "alpha"),
        fie:found($collection, "beta"),
        ft:get-field($collection || "/text.txt", "fie-text")
    )
};

declare
    %test:assertEquals("", "text.txt", "beta gamma")
function fie:open-entry-is-written-by-close() {
    let $collection := fie:collection("open-entry")
    let $_ := ft:index($collection || "/text.txt", fie:entry("beta"), false())
    let $before := fie:found($collection, "beta")
    let $_ := ft:index($collection || "/text.txt", fie:entry("gamma"), false())
    let $_ := ft:close()
    return (
        $before,
        fie:found($collection, "(beta AND gamma)"),
        string-join(ft:search($collection || "/", "fie-text:gamma")/search/field, " ")
    )
};

declare
    %test:assertEquals("doc.xml text.txt", 1)
function fie:reindex-of-a-configured-collection() {
    let $collection := fie:collection("reindex-configured")
    let $_ := xmldb:reindex($collection)
    return (
        fie:found($collection, "alpha"),
        count(collection($collection)//p[ft:query(., "stored")])
    )
};

declare
    %test:assertEquals("doc.xml text.txt", 1)
function fie:reindex-of-a-document() {
    let $collection := fie:collection("reindex-document")
    let $_ := (xmldb:reindex($collection, "doc.xml"), xmldb:reindex($collection, "text.txt"))
    return (
        fie:found($collection, "alpha"),
        count(collection($collection)//p[ft:query(., "stored")])
    )
};

declare
    %test:assertEquals("doc.xml", "")
function fie:storing-again-removes-the-entry() {
    let $collection := fie:collection("store-again")
    let $_ := xmldb:store($collection, "text.txt", "stored again", "text/plain")
    let $text-stored := fie:found($collection, "alpha")
    let $_ := xmldb:store($collection, "doc.xml", <r><p>stored again</p></r>)
    return ($text-stored, fie:found($collection, "alpha"))
};

declare
    %test:assertEquals("doc.xml text.txt", "")
function fie:removal-of-the-collection() {
    let $collection := fie:collection("removal")
    let $before := fie:found($collection, "alpha")
    let $_ := xmldb:remove($collection)
    return ($before, fie:found($collection, "alpha"))
};
