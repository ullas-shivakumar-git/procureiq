package com.ullas.procureiq.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.policy.PolicySearch;
import com.ullas.procureiq.security.Actor;
import com.ullas.procureiq.service.PurchaseRequestService;
import com.ullas.procureiq.service.PurchaseRequestService.CreateCommand;
import com.ullas.procureiq.service.QuoteService;
import com.ullas.procureiq.service.SupplierRecommender;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The agent-facing tool surface. Each tool is a thin adapter over the same services the REST API
 * uses, so the UI and agents get identical validation, policy and audit behaviour.
 */
@Component
public class McpTools {

    /** Thrown for bad tool arguments; reported to the agent as a tool error it can correct. */
    public static class ToolArgumentException extends RuntimeException {
        public ToolArgumentException(String message) {
            super(message);
        }
    }

    public record ToolDefinition(String name, String description, Map<String, Object> inputSchema) {
    }

    private final PurchaseRequestService requests;
    private final SupplierRecommender recommender;
    private final QuoteService quotes;
    private final Clock clock;
    /** Present only when policy search is enabled (postgres profile). */
    private final PolicySearch policySearch;

    public McpTools(PurchaseRequestService requests, SupplierRecommender recommender, QuoteService quotes, Clock clock,
                    ObjectProvider<PolicySearch> policySearch) {
        this.requests = requests;
        this.recommender = recommender;
        this.quotes = quotes;
        this.clock = clock;
        this.policySearch = policySearch.getIfAvailable();
    }

    public boolean hasPolicySearch() {
        return policySearch != null;
    }

    public List<ToolDefinition> definitions() {
        List<ToolDefinition> tools = new ArrayList<>(List.of(
                new ToolDefinition("create_purchase_request",
                        "Create a purchase request from a free-text description (item, quantity, budget, date, city). "
                                + "Approval routing and supplier choice are applied by deterministic policy; approving is "
                                + "left to people and is not available as a tool. "
                                + "Pass the same idempotencyKey when retrying so the request is created once.",
                        schema(Map.of(
                                        "text", prop("string", "The request in plain language, e.g. 'Need 25 laptops in Bangalore by 15 Oct, budget 20 lakh'"),
                                        "requester", prop("string", "The employee you are raising it for (agent tokens only); "
                                                + "other callers always raise requests as themselves"),
                                        "idempotencyKey", prop("string", "Optional unique key for safe retries")),
                                List.of("text"))),
                new ToolDefinition("get_request_status",
                        "Get a purchase request's status, approval level, amounts, risk flags and audit trail.",
                        schema(Map.of("id", prop("integer", "Purchase request id")), List.of("id"))),
                new ToolDefinition("list_pending_approvals",
                        "List purchase requests waiting for approval, oldest first.",
                        schema(Map.of(), List.of())),
                new ToolDefinition("recommend_suppliers",
                        "Rank suppliers for a category with reasons, and fetch live quotes for the quantity.",
                        schema(Map.of(
                                        "category", Map.of("type", "string", "enum",
                                                Arrays.stream(Category.values()).map(Enum::name).toList()),
                                        "quantity", prop("integer", "Number of units, > 0")),
                                List.of("category", "quantity")))));
        if (policySearch != null) {
            tools.add(new ToolDefinition("search_policy",
                    "Search ProcureIQ Corp's purchasing policies and supplier contracts. Call this before answering "
                            + "any question about rules, approval limits, supplier terms, penalties, warranties or payment "
                            + "terms; do not answer those from memory. Cite the title and section of each result you use. "
                            + "When covered is false, say the policies do not cover the question instead of guessing.",
                    schema(Map.of(
                                    "question", Map.of("type", "string", "maxLength", PolicySearch.MAX_QUESTION_LENGTH,
                                            "description", "The question in plain language, e.g. 'What is ErgoNest's late delivery penalty?'"),
                                    "doc_type", Map.of("type", "string", "enum", List.of("policy", "contract"),
                                            "description", "Optional: only policies or only supplier contracts"),
                                    "top_k", Map.of("type", "integer", "minimum", 1, "maximum", PolicySearch.MAX_TOP_K,
                                            "description", "How many sections to return, default 5")),
                            List.of("question"))));
        }
        return List.copyOf(tools);
    }

    /** @return a JSON-serialisable result */
    /** @param actor the caller, from the bearer token */
    public Object call(String name, JsonNode args, Actor actor) {
        return switch (name) {
            case "create_purchase_request" -> requests.create(new CreateCommand(
                    requiredText(args, "text"), actor, optionalText(args, "requester"), null,
                    optionalText(args, "idempotencyKey"), false));
            case "get_request_status" -> {
                long id = requiredLong(args, "id");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("request", requests.get(id));
                out.put("audit", requests.audit(id));
                yield out;
            }
            case "list_pending_approvals" -> requests.pending();
            case "recommend_suppliers" -> {
                Category category = parseCategory(requiredText(args, "category"));
                int qty = (int) requiredLong(args, "quantity");
                if (qty <= 0) {
                    throw new ToolArgumentException("quantity must be > 0");
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ranked", recommender.recommend(category, null, null, LocalDate.now(clock), 5));
                out.put("quotes", quotes.quotes(category, qty));
                yield out;
            }
            case "search_policy" -> {
                if (policySearch == null) {
                    throw new UnknownToolException(name);
                }
                JsonNode topK = args == null ? null : args.get("top_k");
                var result = policySearch.search(requiredText(args, "question"), optionalText(args, "doc_type"),
                        topK == null || topK.isNull() ? 5 : (int) requiredLong(args, "top_k"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("covered", result.covered());
                out.put("results", result.results().stream().map(h -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("slug", h.slug());
                    r.put("title", h.title());
                    r.put("section", h.section());
                    r.put("text", h.text());
                    r.put("similarity", h.similarity());
                    return r;
                }).toList());
                yield out;
            }
            default -> throw new UnknownToolException(name);
        };
    }

    public static class UnknownToolException extends RuntimeException {
        public UnknownToolException(String name) {
            super("Unknown tool: " + name);
        }
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        s.put("required", required);
        s.put("additionalProperties", false);
        return s;
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    private static String requiredText(JsonNode args, String field) {
        String v = optionalText(args, field);
        if (v == null) {
            throw new ToolArgumentException("Missing required argument: " + field);
        }
        return v;
    }

    private static String optionalText(JsonNode args, String field) {
        JsonNode n = args == null ? null : args.get(field);
        if (n == null || n.isNull()) {
            return null;
        }
        String s = n.asText().strip();
        return s.isEmpty() ? null : s;
    }

    private static long requiredLong(JsonNode args, String field) {
        JsonNode n = args == null ? null : args.get(field);
        if (n == null || n.isNull()) {
            throw new ToolArgumentException("Missing required argument: " + field);
        }
        if (n.canConvertToLong() && n.isIntegralNumber()) {
            return n.asLong();
        }
        try {
            return Long.parseLong(n.asText().strip());
        } catch (NumberFormatException e) {
            throw new ToolArgumentException(field + " must be an integer");
        }
    }

    private static Category parseCategory(String value) {
        try {
            return Category.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ToolArgumentException("category must be one of " + Arrays.toString(Category.values()));
        }
    }
}
