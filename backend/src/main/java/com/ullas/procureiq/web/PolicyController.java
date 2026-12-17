package com.ullas.procureiq.web;

import com.ullas.procureiq.policy.PolicyAnswer;
import com.ullas.procureiq.policy.PolicyAnswerService;
import com.ullas.procureiq.policy.PolicyIngestor;
import com.ullas.procureiq.policy.PolicyRetriever;
import com.ullas.procureiq.policy.PolicySearch;
import com.ullas.procureiq.policy.PolicySearchDisabledException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/policy")
@Tag(name = "Policy search")
public class PolicyController {

    public record AskBody(
            @Schema(example = "What is ErgoNest's late delivery penalty?")
            @NotBlank @Size(max = PolicySearch.MAX_QUESTION_LENGTH) String question) {
    }

    private final ObjectProvider<PolicyAnswerService> answers;
    private final ObjectProvider<PolicyRetriever> retriever;
    private final ObjectProvider<PolicyIngestor> ingestor;

    public PolicyController(ObjectProvider<PolicyAnswerService> answers, ObjectProvider<PolicyRetriever> retriever,
                            ObjectProvider<PolicyIngestor> ingestor) {
        this.answers = answers;
        this.retriever = retriever;
        this.ingestor = ingestor;
    }

    @PostMapping("/ask")
    @Operation(summary = "Answer a policy question with cited policy and contract sections",
            description = "Returns 503 when policy search is off (H2 mode) or the embedding model is unreachable.")
    public PolicyAnswer ask(@Valid @RequestBody AskBody body) {
        PolicyAnswerService service = answers.getIfAvailable();
        if (service == null) {
            throw new PolicySearchDisabledException();
        }
        return service.ask(body.question());
    }

    @GetMapping("/status")
    @Operation(summary = "Whether policy search is on, its mode, and how many documents and chunks are indexed")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        PolicyRetriever r = retriever.getIfAvailable();
        PolicyIngestor i = ingestor.getIfAvailable();
        out.put("enabled", r != null);
        if (r != null && i != null) {
            out.put("mode", r.mode().name().toLowerCase(Locale.ROOT));
            out.putAll(i.counts());
        }
        return out;
    }
}
