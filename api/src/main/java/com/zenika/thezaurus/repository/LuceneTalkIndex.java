package com.zenika.thezaurus.repository;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.FieldDoc;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.IOUtils;

final class LuceneTalkIndex implements AutoCloseable {
    private static final Sort SORT = new Sort(
            new SortField("dateSort", SortField.Type.STRING, true),
            new SortField("titleSort", SortField.Type.STRING),
            new SortField("idSort", SortField.Type.STRING));

    private ByteBuffersDirectory directory;
    private StandardAnalyzer analyzer;
    private IndexWriter writer;
    private SearcherManager searchers;

    void create() throws IOException {
        directory = new ByteBuffersDirectory();
        analyzer = new StandardAnalyzer();
        writer = new IndexWriter(directory, new IndexWriterConfig(analyzer));
        searchers = new SearcherManager(writer, null);
    }

    void delete(String id) throws IOException {
        writer.deleteDocuments(new Term("id", id));
    }

    void upsert(List<Map<String, Object>> batch) throws IOException {
        for (var fields : batch) {
            String id = (String) fields.get("id");
            var document = new Document();
            document.add(new StringField("id", id, Field.Store.YES));
            for (var entry : fields.entrySet()) {
                String name = entry.getKey();
                Object value = entry.getValue();
                if (name.equals("id")) {
                    continue;
                }
                if (name.endsWith("Sort")) {
                    document.add(new SortedDocValuesField(name, new BytesRef((String) value)));
                } else if (value instanceof Number number) {
                    document.add(new LongPoint(name, number.longValue()));
                } else if (value instanceof List<?> values) {
                    for (var term : values) {
                        document.add(new StringField(name, (String) term, Field.Store.NO));
                    }
                } else {
                    document.add(new StringField(name, value.toString(), Field.Store.NO));
                }
            }
            writer.updateDocument(new Term("id", id), document);
        }
    }

    void publish() throws IOException {
        searchers.maybeRefreshBlocking();
    }

    long indexBytes() throws IOException {
        long size = 0;
        for (String filename : directory.listAll()) {
            size += directory.fileLength(filename);
        }
        return size;
    }

    Hits search(List<TalkSearchFields.Clause> clauses, long offset, int limit) throws IOException {
        var searcher = searchers.acquire();
        try {
            Query query = query(clauses);
            int total = searcher.count(query);
            if (offset >= total) {
                return new Hits(List.of(), total);
            }
            int end = (int) Math.min(offset + limit, total);
            var hits = searcher.search(query, end, SORT).scoreDocs;
            var stored = searcher.storedFields();
            var ids = new ArrayList<String>(end - (int) offset);
            for (int i = (int) offset; i < hits.length; i++) {
                ids.add(stored.document(hits[i].doc).get("id"));
            }
            return new Hits(ids, total);
        } finally {
            searchers.release(searcher);
        }
    }

    void visitCandidates(List<TalkSearchFields.Clause> clauses, CandidateVisitor visitor) throws IOException {
        var searcher = searchers.acquire();
        try {
            Query query = query(clauses);
            var stored = searcher.storedFields();
            FieldDoc after = null;
            int batchSize = 4096;
            while (true) {
                var hits = searcher.searchAfter(after, query, batchSize, SORT).scoreDocs;
                for (var hit : hits) {
                    visitor.visit(stored.document(hit.doc).get("id"));
                }
                if (hits.length < batchSize) {
                    break;
                }
                after = (FieldDoc) hits[hits.length - 1];
            }
        } finally {
            searchers.release(searcher);
        }
    }

    @FunctionalInterface
    interface CandidateVisitor {
        void visit(String id) throws IOException;
    }

    private static Query query(List<TalkSearchFields.Clause> clauses) {
        if (clauses.isEmpty()) {
            return new MatchAllDocsQuery();
        }
        var result = new BooleanQuery.Builder();
        for (var clause : clauses) {
            Query query =
                    switch (clause) {
                        case TalkSearchFields.Terms terms
                        when terms.values().size() == 1 ->
                            new TermQuery(new Term(terms.field(), terms.values().getFirst()));
                        case TalkSearchFields.Terms terms ->
                            new TermInSetQuery(
                                    terms.field(),
                                    terms.values().stream().map(BytesRef::new).toList());
                        case TalkSearchFields.Range range ->
                            LongPoint.newRangeQuery(
                                    range.field(),
                                    range.lower() == null ? Long.MIN_VALUE : range.lower(),
                                    range.upper() == null ? Long.MAX_VALUE : range.upper());
                    };
            result.add(query, BooleanClause.Occur.FILTER);
        }
        return result.build();
    }

    @Override
    public void close() throws IOException {
        try {
            IOUtils.close(searchers, writer, analyzer, directory);
        } finally {
            searchers = null;
            writer = null;
            analyzer = null;
            directory = null;
        }
    }

    record Hits(List<String> ids, int total) {}
}
