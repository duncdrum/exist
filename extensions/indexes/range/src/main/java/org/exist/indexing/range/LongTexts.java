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
package org.exist.indexing.range;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexOptions;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.PostingsEnum;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.AutomatonQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.ConstantScoreScorerSupplier;
import org.apache.lucene.search.ConstantScoreWeight;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.ScorerSupplier;
import org.apache.lucene.search.TwoPhaseIterator;
import org.apache.lucene.search.Weight;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.StringHelper;
import org.apache.lucene.util.automaton.CompiledAutomaton;
import org.exist.indexing.lucene.BinaryTokenStream;
import org.exist.indexing.lucene.LuceneFieldNames;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The texts that are too long for a Lucene term. The index keeps such a text, as the analyzer left it, as a stored
 * value in a field of its own ({@link LuceneFieldNames#longTextField}), next to a term that marks the node. A query
 * reads the texts of the marked nodes and compares them, so that the answer is the same as for a text that is a term.
 */
final class LongTexts {

    /** The most bytes of a term; Lucene refuses the whole document for a longer one. */
    static final int MAX_TERM_LENGTH = IndexWriter.MAX_TERM_LENGTH;

    private static final int MAX_BYTES_PER_CHAR = 3;

    /** The term that a node with a long text has in the field of the long texts. */
    private static final String MARK = "1";

    private LongTexts() {
    }

    /**
     * The fields to write for a field: the field itself, unless its text gives a term that is too long.
     *
     * @param name the configured or encoded name
     * @param field the field
     * @param analyzer the analyzer of the field
     * @return the fields
     * @throws IOException if the text cannot be analyzed
     */
    static List<Field> fields(final String name, final Field field, final Analyzer analyzer) throws IOException {
        final boolean isText = field.fieldType().indexOptions() != IndexOptions.NONE && field.stringValue() != null;
        if (!isText || isShort(field, analyzer)) {
            return List.of(field);
        }
        final List<BytesRef> terms = field.fieldType().tokenized()
                ? analyze(name, field.stringValue(), analyzer)
                : List.of(new BytesRef(field.stringValue()));
        if (terms.stream().noneMatch(LongTexts::isLong)) {
            // a text that has been analyzed is not analyzed again; one that gives no term still leaves its field
            return terms.size() == 1 ? List.of(textField(field.name(), terms.getFirst())) : List.of(field);
        }
        final String longTexts = LuceneFieldNames.longTextField(name);
        final List<Field> fields = new ArrayList<>(terms.size() + 1);
        fields.add(new StringField(longTexts, MARK, Field.Store.NO));
        for (final BytesRef term : terms) {
            fields.add(isLong(term)
                    ? new StoredField(longTexts, term)
                    : textField(field.name(), term));
        }
        return fields;
    }

    private static Field textField(final String name, final BytesRef term) {
        return new TextField(name, new BinaryTokenStream(term));
    }

    static boolean isLong(final BytesRef term) {
        return term.length > MAX_TERM_LENGTH;
    }

    /** Whether the text cannot give a long term. Filters and collations may lengthen a text by any factor. */
    private static boolean isShort(final Field field, final Analyzer analyzer) {
        final boolean keepsLength = !field.fieldType().tokenized()
                || (analyzer instanceof final RangeIndexAnalyzer range
                        && !range.hasFilters()
                        && range.getCollator() == null);
        return keepsLength && (long) field.stringValue().length() * MAX_BYTES_PER_CHAR <= MAX_TERM_LENGTH;
    }

    private static List<BytesRef> analyze(final String name, final String text, final Analyzer analyzer)
            throws IOException {
        try (final TokenStream stream = analyzer.tokenStream(name, new StringReader(text))) {
            final TermToBytesRefAttribute term = stream.addAttribute(TermToBytesRefAttribute.class);
            final List<BytesRef> terms = new ArrayList<>();
            stream.reset();
            while (stream.incrementToken()) {
                terms.add(BytesRef.deepCopyOf(term.getBytesRef()));
            }
            stream.end();
            return terms;
        }
    }

    /**
     * The queries of many keys, as {@link IndexedKey#anyOfInParts} builds them, with the nodes whose long text one of
     * the keys matches.
     *
     * @param field the Lucene field
     * @param keys the keys, at least one
     * @param operator the operator
     * @param limit the most clauses one query may have
     * @return the queries, at least one
     */
    static List<Query> queries(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator,
            final int limit) {
        final Query longTexts = query(field, keys, operator);
        if (longTexts == null) {
            return IndexedKey.anyOfInParts(field, keys, operator, limit);
        }
        final int limitOfPart = Math.max(1, limit - 1);
        final List<Query> parts = new ArrayList<>(IndexedKey.anyOfInParts(field, keys, operator, limitOfPart));
        parts.set(0, new BooleanQuery.Builder()
                .add(parts.getFirst(), BooleanClause.Occur.SHOULD)
                .add(longTexts, BooleanClause.Occur.SHOULD)
                .build());
        return parts;
    }

    /**
     * The query for the nodes with a long text that one of the keys matches.
     *
     * @return the query, or null if no long text can match
     */
    private static @Nullable Query query(final String field, final List<IndexedKey> keys,
            final RangeIndex.Operator operator) {
        // the keys of a large sequence repeat, and each is compared with each text
        final Set<Test> tests = new LinkedHashSet<>();
        for (final IndexedKey key : keys) {
            final Test test = key.longTextTest(operator);
            if (test != null) {
                tests.add(test);
            }
        }
        return tests.isEmpty() ? null : new LongTextQuery(LuceneFieldNames.longTextField(field), List.copyOf(tests));
    }

    /** What a key asks of a long text. A query is cached by it, so it has to be equal to another that asks the same. */
    sealed interface Test {

        boolean matches(BytesRef text);
    }

    /** Matches every text. */
    record Any() implements Test {
        @Override
        public boolean matches(final BytesRef text) {
            return true;
        }

        @Override
        public String toString() {
            return "any";
        }
    }

    /**
     * Compares a text with a key as the terms are compared, by their bytes.
     *
     * @param operator any operator but {@link RangeIndex.Operator#MATCH}
     * @param key the analyzed key
     */
    record Compared(RangeIndex.Operator operator, BytesRef key) implements Test {
        @Override
        public boolean matches(final BytesRef text) {
            return switch (operator) {
                case EQ -> text.bytesEquals(key);
                case NE -> !text.bytesEquals(key);
                case LT -> text.compareTo(key) < 0;
                case LE -> text.compareTo(key) <= 0;
                case GT -> text.compareTo(key) > 0;
                case GE -> text.compareTo(key) >= 0;
                case STARTS_WITH -> StringHelper.startsWith(text, key);
                case ENDS_WITH -> StringHelper.endsWith(text, key);
                case CONTAINS -> latin1(text).contains(latin1(key));
                case MATCH -> throw new IllegalStateException("a pattern is not compared by its bytes");
            };
        }

        @Override
        public String toString() {
            return operator + " " + Term.toString(key);
        }

        /** The bytes as characters, one each. */
        private static String latin1(final BytesRef bytes) {
            return new String(bytes.bytes, bytes.offset, bytes.length, StandardCharsets.ISO_8859_1);
        }
    }

    /**
     * Runs the pattern of a query on a text as Lucene runs it on a term.
     *
     * @param pattern the query
     */
    record Matched(AutomatonQuery pattern) implements Test {
        @Override
        public boolean matches(final BytesRef text) {
            final CompiledAutomaton compiled = pattern.getCompiled();
            return switch (compiled.type) {
                case NONE -> false;
                case ALL -> true;
                case SINGLE -> text.bytesEquals(compiled.term);
                case NORMAL -> compiled.getByteRunnable().run(text.bytes, text.offset, text.length);
            };
        }

        @Override
        public String toString() {
            return "matches " + pattern;
        }
    }

    /**
     * The long texts of a node.
     *
     * @param storedFields the stored fields of the segment
     * @param field the field of the long texts
     * @param luceneDoc the document of the node in the segment
     * @return the texts, each once
     */
    static Set<BytesRef> read(final StoredFields storedFields, final String field, final int luceneDoc)
            throws IOException {
        final Set<BytesRef> texts = new LinkedHashSet<>();
        for (final IndexableField stored : storedFields.document(luceneDoc, Set.of(field)).getFields(field)) {
            texts.add(stored.binaryValue());
        }
        return texts;
    }

    /**
     * The marked nodes of a segment.
     *
     * @param reader the segment
     * @param field the field of the long texts
     * @return the nodes, removed ones included, or null if the segment has none
     */
    static @Nullable PostingsEnum marked(final LeafReader reader, final String field) throws IOException {
        return reader.postings(new Term(field, MARK), PostingsEnum.NONE);
    }

    /** Finds the marked nodes with a text that passes one of the tests. */
    private static final class LongTextQuery extends Query {

        /** About the bytes of a text, in the unit of Lucene, a simple operation: the texts are read last. */
        private static final float MATCH_COST = MAX_TERM_LENGTH;

        private final String field;
        private final List<Test> tests;

        LongTextQuery(final String field, final List<Test> tests) {
            this.field = field;
            this.tests = tests;
        }

        @Override
        public Weight createWeight(final IndexSearcher searcher, final ScoreMode scoreMode, final float boost) {
            return new ConstantScoreWeight(this, boost) {
                @Override
                public @Nullable ScorerSupplier scorerSupplier(final LeafReaderContext context) throws IOException {
                    final PostingsEnum marked = marked(context.reader(), field);
                    if (marked == null) {
                        return null;
                    }
                    final StoredFields storedFields = context.reader().storedFields();
                    final TwoPhaseIterator matching = new TwoPhaseIterator(marked) {
                        @Override
                        public boolean matches() throws IOException {
                            return anyMatches(read(storedFields, field, marked.docID()));
                        }

                        @Override
                        public float matchCost() {
                            return MATCH_COST;
                        }
                    };
                    return ConstantScoreScorerSupplier.fromIterator(
                            TwoPhaseIterator.asDocIdSetIterator(matching), score(), scoreMode,
                            context.reader().maxDoc());
                }

                @Override
                public boolean isCacheable(final LeafReaderContext context) {
                    return true;
                }
            };
        }

        private boolean anyMatches(final Set<BytesRef> texts) {
            return texts.stream().anyMatch(text -> tests.stream().anyMatch(test -> test.matches(text)));
        }

        @Override
        public void visit(final QueryVisitor visitor) {
            if (visitor.acceptField(field)) {
                visitor.visitLeaf(this);
            }
        }

        @Override
        public String toString(final String defaultField) {
            return field + ":{" + tests.stream().map(Test::toString).collect(Collectors.joining(" | ")) + "}";
        }

        @Override
        public boolean equals(final Object other) {
            return other instanceof final LongTextQuery query
                    && field.equals(query.field)
                    && tests.equals(query.tests);
        }

        @Override
        public int hashCode() {
            return Objects.hash(classHash(), field, tests);
        }
    }
}
