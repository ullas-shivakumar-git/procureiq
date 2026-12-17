package com.ullas.procureiq.policy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the policy and contract sections that answer a question. One SQL query per search.
 *
 * <p>Hybrid mode (the default) takes the top 20 chunks by vector similarity and the top 20 by keyword
 * rank, and merges the two lists with Reciprocal Rank Fusion: score = 1/(60 + vector rank) +
 * 1/(60 + keyword rank). RRF only looks at ranks, so it needs no tuning to mix a cosine similarity
 * (0..1) with a text rank (unbounded); 60 is the constant from the original RRF paper.
 *
 * <p>Three details, each found by running the query on real Postgres:
 * <ul>
 *   <li>Keywords are joined with OR. plainto_tsquery joins them with AND, and "what penalty applies if
 *       ErgoNest chairs arrive late" then matched nothing; with OR it finds the right section.</li>
 *   <li>Amounts are spelled one way first (see {@link AmountText}).</li>
 *   <li>"Not covered" is decided on cosine similarity, never on the fused score, which only reflects
 *       rank: the best match for "travel expenses" still has rank 1.</li>
 * </ul>
 *
 * <p>There is no vector index: ~200 chunks are compared exactly, which takes a few milliseconds and
 * never misses a match. An HNSW index becomes worth it at tens of thousands of chunks.
 */
public class PolicyRetriever implements PolicySearch {

    private static final Logger log = LoggerFactory.getLogger(PolicyRetriever.class);

    private static final Set<String> DOC_TYPES = Set.of("policy", "contract");

    /** Keyword query with OR between the words: plainto_tsquery's '&' becomes '|'. */
    private static final String OR_QUERY =
            "to_tsquery('english', replace(CAST(plainto_tsquery('english', :question) AS text), '&', '|'))";

    private static final String SCOPED = """
            scoped AS (
              SELECT c.id, c.section, c.content, c.content_tsv, d.slug, d.title, d.doc_type,
                     1 - (c.embedding <=> q.v) AS similarity
              FROM q, policy_chunk c JOIN policy_document d ON d.id = c.document_id
              WHERE CAST(:docType AS text) IS NULL OR d.doc_type = :docType
            )""";

    static final String HYBRID_SQL = """
            WITH q AS (
              SELECT CAST(:qvec AS vector) AS v, %s AS t
            ),
            %s,
            vec AS (
              SELECT id, row_number() OVER (ORDER BY similarity DESC, id) AS r
              FROM scoped ORDER BY r LIMIT 20
            ),
            kw AS (
              SELECT s.id, row_number() OVER (ORDER BY ts_rank_cd(s.content_tsv, q.t) DESC, s.id) AS r
              FROM scoped s, q WHERE s.content_tsv @@ q.t ORDER BY r LIMIT 20
            )
            SELECT s.slug, s.title, s.doc_type, s.section, s.content, s.similarity,
                   COALESCE(1.0 / (60 + vec.r), 0) + COALESCE(1.0 / (60 + kw.r), 0) AS score,
                   (SELECT max(similarity) FROM scoped) AS best_similarity
            FROM vec FULL JOIN kw USING (id) JOIN scoped s USING (id)
            ORDER BY score DESC, s.id
            LIMIT :topK
            """.formatted(OR_QUERY, SCOPED);

    static final String VECTOR_SQL = """
            WITH q AS (
              SELECT CAST(:qvec AS vector) AS v
            ),
            %s
            SELECT slug, title, doc_type, section, content, similarity, similarity AS score,
                   (SELECT max(similarity) FROM scoped) AS best_similarity
            FROM scoped
            ORDER BY similarity DESC, id
            LIMIT :topK
            """.formatted(SCOPED);

    static final String KEYWORD_SQL = """
            WITH q AS (
              SELECT %s AS t
            )
            SELECT d.slug, d.title, d.doc_type, c.section, c.content,
                   CAST(NULL AS double precision) AS similarity,
                   ts_rank_cd(c.content_tsv, q.t) AS score,
                   CAST(NULL AS double precision) AS best_similarity
            FROM q, policy_chunk c JOIN policy_document d ON d.id = c.document_id
            WHERE (CAST(:docType AS text) IS NULL OR d.doc_type = :docType) AND c.content_tsv @@ q.t
            ORDER BY score DESC, c.id
            LIMIT :topK
            """.formatted(OR_QUERY);

    private final JdbcClient jdbc;
    private final EmbeddingClient embeddings;
    private final RagMode mode;
    private final double minSimilarity;

    public PolicyRetriever(JdbcClient jdbc, EmbeddingClient embeddings, RagMode mode, double minSimilarity) {
        this.jdbc = jdbc;
        this.embeddings = embeddings;
        this.mode = mode;
        this.minSimilarity = minSimilarity;
    }

    public RagMode mode() {
        return mode;
    }

    @Override
    public PolicySearchResult search(String question, String docType, int topK) {
        String q = validate(question, docType, topK);
        String type = docType == null || docType.isBlank() ? null : docType.strip().toLowerCase(Locale.ROOT);
        String normalized = AmountText.normalize(q);
        long started = System.nanoTime();

        List<Row> rows;
        if (mode == RagMode.KEYWORD) {
            rows = jdbc.sql(KEYWORD_SQL)
                    .param("question", normalized).param("docType", type).param("topK", topK)
                    .query(PolicyRetriever::row).list();
        } else {
            String vector = toLiteral(embeddings.embedQuery(normalized)); // outside any transaction
            var spec = jdbc.sql(mode == RagMode.HYBRID ? HYBRID_SQL : VECTOR_SQL)
                    .param("qvec", vector).param("docType", type).param("topK", topK);
            if (mode == RagMode.HYBRID) {
                spec = spec.param("question", normalized);
            }
            rows = spec.query(PolicyRetriever::row).list();
        }

        Double best = rows.isEmpty() ? null : rows.get(0).bestSimilarity();
        boolean covered = mode == RagMode.KEYWORD ? !rows.isEmpty() : best != null && best >= minSimilarity;
        List<PolicyHit> hits = covered ? rows.stream().map(Row::hit).toList() : List.of();
        log.info("Policy search ({}) \"{}\" -> {} in {} ms (best similarity {})", mode.name().toLowerCase(Locale.ROOT),
                normalized, covered ? hits.size() + " sections" : "not covered",
                (System.nanoTime() - started) / 1_000_000, best == null ? "-" : "%.3f".formatted(best));
        return new PolicySearchResult(covered, mode, best, hits);
    }

    private static String validate(String question, String docType, int topK) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        String q = question.strip();
        if (q.length() > MAX_QUESTION_LENGTH) {
            throw new IllegalArgumentException("question must be at most " + MAX_QUESTION_LENGTH + " characters");
        }
        if (docType != null && !docType.isBlank() && !DOC_TYPES.contains(docType.strip().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("doc_type must be policy or contract");
        }
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new IllegalArgumentException("top_k must be between 1 and " + MAX_TOP_K);
        }
        return q;
    }

    /** pgvector's text form: [0.1,0.2,...], cast to vector in SQL. Avoids a driver-specific type. */
    static String toLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    private record Row(PolicyHit hit, Double bestSimilarity) {
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        double similarity = rs.getDouble("similarity");
        Double sim = rs.wasNull() ? null : similarity;
        double best = rs.getDouble("best_similarity");
        Double bestSim = rs.wasNull() ? null : best;
        return new Row(new PolicyHit(rs.getString("slug"), rs.getString("title"), rs.getString("doc_type"),
                rs.getString("section"), rs.getString("content"), sim, rs.getDouble("score")), bestSim);
    }
}
