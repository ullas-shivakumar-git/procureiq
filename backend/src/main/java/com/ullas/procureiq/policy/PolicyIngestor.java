package com.ullas.procureiq.policy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Loads resources/policies/*.md into policy_document and policy_chunk.
 *
 * <ol>
 *   <li>Hash each file. Skip it if the hash and the embedding model match what is stored.</li>
 *   <li>Split it into chunks ({@link PolicyMarkdown}) and embed them, before any transaction opens:
 *       a slow model must never hold a database connection.</li>
 *   <li>Replace that document's rows in one transaction, so a search never sees half a document.</li>
 *   <li>Delete documents whose file is gone.</li>
 * </ol>
 * If the embedding model is down, it logs a warning, keeps the rows already stored, and the app starts.
 */
public class PolicyIngestor {

    private static final Logger log = LoggerFactory.getLogger(PolicyIngestor.class);

    static final String LOCATION = "classpath:policies/*.md";

    public record Report(int files, int embedded, int unchanged, int deleted, boolean complete) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final EmbeddingClient embeddings;
    private final String location;

    public PolicyIngestor(JdbcClient jdbc, TransactionTemplate tx, EmbeddingClient embeddings) {
        this(jdbc, tx, embeddings, LOCATION);
    }

    PolicyIngestor(JdbcClient jdbc, TransactionTemplate tx, EmbeddingClient embeddings, String location) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.embeddings = embeddings;
        this.location = location;
    }

    public Report ingest() {
        long started = System.currentTimeMillis();
        Map<String, String> files = readFiles();
        Map<String, String> stored = storedFingerprints();

        int embedded = 0;
        int unchanged = 0;
        boolean complete = true;
        for (var file : files.entrySet()) {
            String slug = file.getKey();
            String text = file.getValue();
            String hash = sha256(text);
            if (fingerprint(hash, embeddings.model()).equals(stored.get(slug))) {
                unchanged++;
                continue;
            }
            PolicyMarkdown.Document doc = PolicyMarkdown.parse(slug, text);
            List<float[]> vectors;
            try {
                vectors = embeddings.embedDocuments(
                        doc.chunks().stream().map(c -> PolicyMarkdown.embeddingText(doc, c)).toList());
            } catch (EmbeddingException e) {
                log.warn("Policy ingestion stopped: {}. Keeping the {} documents already stored; "
                        + "policy search may be out of date until the embedding model is reachable.", e.getMessage(), stored.size());
                complete = false;
                break;
            }
            tx.executeWithoutResult(status -> replace(doc, hash, vectors));
            embedded++;
        }

        Set<String> gone = new LinkedHashSet<>(stored.keySet());
        gone.removeAll(files.keySet());
        for (String slug : gone) {
            jdbc.sql("DELETE FROM policy_document WHERE slug = :slug").param("slug", slug).update();
        }

        Report report = new Report(files.size(), embedded, unchanged, gone.size(), complete);
        log.info("Policy ingestion: {} files, {} embedded, {} unchanged, {} deleted in {} ms (model {})",
                report.files(), report.embedded(), report.unchanged(), report.deleted(),
                System.currentTimeMillis() - started, embeddings.model());
        return report;
    }

    private void replace(PolicyMarkdown.Document doc, String hash, List<float[]> vectors) {
        jdbc.sql("DELETE FROM policy_document WHERE slug = :slug").param("slug", doc.slug()).update();
        long id = jdbc.sql("""
                        INSERT INTO policy_document (slug, title, doc_type, content_hash, embed_model)
                        VALUES (:slug, :title, :docType, :hash, :model) RETURNING id""")
                .param("slug", doc.slug()).param("title", doc.title()).param("docType", doc.docType())
                .param("hash", hash).param("model", embeddings.model())
                .query(Long.class).single();
        for (int i = 0; i < doc.chunks().size(); i++) {
            PolicyMarkdown.Chunk chunk = doc.chunks().get(i);
            jdbc.sql("""
                            INSERT INTO policy_chunk (document_id, doc_title, section, chunk_index, content, embedding)
                            VALUES (:documentId, :title, :section, :index, :content, CAST(:embedding AS vector))""")
                    .param("documentId", id).param("title", doc.title()).param("section", chunk.section())
                    .param("index", chunk.index()).param("content", chunk.content())
                    .param("embedding", PolicyRetriever.toLiteral(vectors.get(i)))
                    .update();
        }
    }

    private Map<String, String> storedFingerprints() {
        Map<String, String> out = new HashMap<>();
        jdbc.sql("SELECT slug, content_hash, embed_model FROM policy_document")
                .query((rs, n) -> out.put(rs.getString("slug"),
                        fingerprint(rs.getString("content_hash"), rs.getString("embed_model"))))
                .list();
        return out;
    }

    private static String fingerprint(String hash, String model) {
        return hash + "|" + model;
    }

    private Map<String, String> readFiles() {
        try {
            Map<String, String> files = new TreeMap<>();
            for (Resource r : new PathMatchingResourcePatternResolver().getResources(location)) {
                String name = r.getFilename();
                if (name == null || !name.endsWith(".md")) {
                    continue;
                }
                files.put(name.substring(0, name.length() - 3), r.getContentAsString(StandardCharsets.UTF_8));
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + location, e);
        }
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** For the status endpoint. */
    public Map<String, Long> counts() {
        long docs = jdbc.sql("SELECT count(*) FROM policy_document").query(Long.class).single();
        long chunks = jdbc.sql("SELECT count(*) FROM policy_chunk").query(Long.class).single();
        return Map.of("documents", docs, "chunks", chunks);
    }
}
