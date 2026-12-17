package com.ullas.procureiq.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ullas.procureiq.ai.LlmClient;
import com.ullas.procureiq.config.ProcureIqProperties;
import com.ullas.procureiq.service.PolicyEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;

/**
 * Policy search exists only when procureiq.rag.enabled=true, which the postgres profile sets: it needs
 * pgvector. In the default H2 mode none of these beans exist, search_policy is left out of the MCP
 * tool list, and /api/policy/ask answers 503.
 */
@Configuration
@ConditionalOnProperty(name = "procureiq.rag.enabled", havingValue = "true")
public class PolicyConfig {

    private static final Logger log = LoggerFactory.getLogger(PolicyConfig.class);

    @Bean
    public EmbeddingClient embeddingClient(ProcureIqProperties props) {
        OpenAiCompatibleEmbeddingClient client = new OpenAiCompatibleEmbeddingClient(props.rag().embedding());
        log.info("Policy search: embedding model {} at {}, mode {}, min similarity {}", client.model(), client.url(),
                props.rag().mode(), props.rag().minSimilarity());
        return client;
    }

    @Bean
    public PolicyRetriever policyRetriever(JdbcClient jdbc, EmbeddingClient embeddings, ProcureIqProperties props) {
        return new PolicyRetriever(jdbc, embeddings, RagMode.parse(props.rag().mode()), props.rag().minSimilarity());
    }

    @Bean
    public PolicyAnswerService policyAnswerService(PolicySearch search, LlmClient llm, PolicyEngine policy,
                                                   ObjectMapper mapper) {
        return new PolicyAnswerService(search, llm, policy, mapper);
    }

    @Bean
    public PolicyIngestor policyIngestor(JdbcClient jdbc, PlatformTransactionManager txManager, EmbeddingClient embeddings) {
        return new PolicyIngestor(jdbc, new TransactionTemplate(txManager), embeddings);
    }

    /**
     * background: the app is usable at once while ~20 documents are embedded (about half a minute on a
     * laptop CPU the first time, then skipped while files are unchanged). blocking: tests. off: never.
     */
    @Bean
    public ApplicationRunner policyIngestion(PolicyIngestor ingestor, ProcureIqProperties props) {
        return args -> {
            switch (props.rag().ingest().toLowerCase(Locale.ROOT)) {
                case "off" -> log.info("Policy ingestion is off (procureiq.rag.ingest=off)");
                case "blocking" -> ingestor.ingest();
                default -> Thread.ofVirtual().name("policy-ingest").start(() -> {
                    try {
                        ingestor.ingest();
                    } catch (RuntimeException e) {
                        log.error("Policy ingestion failed", e);
                    }
                });
            }
        };
    }
}
