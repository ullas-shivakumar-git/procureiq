# ProcureIQ: AI procurement intake copilot

A small version of Zycus's **Merlin Intake**. A requester writes what they need in plain language:

> *Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh*

ProcureIQ then:

1. **Parses the text.** An LLM (Anthropic or an OpenAI/Azure-compatible model) turns the text into a structured request. The output is **validated**, and a deterministic rule-based parser takes over when no LLM is configured or the LLM output fails validation.
2. **Applies approval policy.** Policy is deterministic Java: below ₹1L is **AUTO**, ₹1L–₹10L goes to a **MANAGER**, above ₹10L goes to **FINANCE**.
3. **Ranks suppliers.** It returns the top 3 with a reason for every point, and can fetch **live quotes in parallel** with a deadline.
4. **Flags risks:** price above market, late-delivery risk, non-preferred supplier, missing budget.
5. **Runs an approval workflow.** The state machine uses **optimistic locking** (`@Version`, stale actions return 409), an **audit trail** written in the same transaction, and **idempotent** creates.
6. **Exposes the same service layer to AI agents** through an **MCP endpoint** (`POST /mcp`, JSON-RPC 2.0) and an OpenAPI description.

It runs with **no API key and no internet**. The UI shows a `RULES` badge for the fallback parser and an `LLM` badge when the model parsed the request.

```
React (Vite)  ──REST──►  Spring Boot 3.3 / Java 21  ──JPA──►  H2 (default) / Postgres (profile)
                              │
                              ├─ IntakeExtractionService ──► LlmClient (Anthropic SDK | OpenAI/Azure-compatible)
                              │        └─ RuleBasedIntakeExtractor (fallback) + LruCache
                              ├─ SupplierRecommender + QuoteService (ExecutorService + CompletableFuture fan-out)
                              ├─ PolicyEngine (deterministic rules)
                              ├─ PurchaseRequestService (transactions, state machine, audit, idempotency)
                              └─ McpController (JSON-RPC 2.0) ── same services, agent-facing
```

---

## Run it

### Prerequisites
- JDK 21. `JAVA_HOME` must point to it.
- Node 18+, needed only to rebuild the UI.
- Maven isn't needed; the project ships `./mvnw`.

### One command (UI + API on :8080)

```bash
cd frontend && npm install && npm run build      # builds the UI into backend/src/main/resources/static
cd ../backend && ./mvnw spring-boot:run           # http://localhost:8080
```

On Windows PowerShell, use `.\mvnw.cmd spring-boot:run`.

| URL | What it is |
|---|---|
| http://localhost:8080 | The app |
| http://localhost:8080/swagger-ui.html | OpenAPI / Swagger UI |
| http://localhost:8080/h2-console | DB console (JDBC URL `jdbc:h2:mem:procureiq`, user `sa`, empty password) |

### Front-end dev mode (hot reload)
```bash
cd backend && ./mvnw spring-boot:run
cd frontend && npm run dev                          # http://localhost:5173, proxies /api and /mcp to :8080
```

### Docker
```bash
docker compose up --build                                                   # H2
SPRING_PROFILES_ACTIVE=postgres docker compose --profile postgres up --build # Postgres 16
```

### Turn on the LLM
Set environment variables before starting (or put them in `.env` for Docker):

| Variable | Values |
|---|---|
| `PROCUREIQ_LLM_PROVIDER` | `none` (default), `anthropic`, `openai` |
| `PROCUREIQ_LLM_API_KEY` | API key. With no key, the app falls back to `none`. |
| `PROCUREIQ_LLM_MODEL` | Optional. Defaults: `claude-opus-5` (anthropic), `gpt-4o-mini` (openai) |
| `PROCUREIQ_LLM_BASE_URL` | Optional. For **Azure OpenAI**, use the deployment URL including `?api-version=...`; the key is then sent as the `api-key` header. |

```bash
PROCUREIQ_LLM_PROVIDER=anthropic PROCUREIQ_LLM_API_KEY=sk-ant-... ./mvnw spring-boot:run
```

### Tests
```bash
cd backend && ./mvnw test      # 77 tests: unit + Spring Boot integration (H2)
```

---

## API

| Method | Path | Notes |
|---|---|---|
| POST | `/api/intake/preview` | `{text, forceRules?}` → extraction, missing fields, top-3 suppliers, policy. Nothing is saved. |
| POST | `/api/requests` | `{text, requester, supplierId?}` + header `Idempotency-Key`. Returns 201 on create; a replay returns 200 with `Idempotent-Replayed: true`. |
| GET | `/api/requests` | List of requests (one query, `JOIN FETCH` supplier) |
| GET | `/api/requests/{id}` | Detail |
| POST | `/api/requests/{id}/approve` · `/reject` · `/issue-po` | `{actor, note?, expectedVersion?}`. Returns 409 on a stale version or an illegal transition. |
| GET | `/api/requests/{id}/audit` | Timeline |
| GET | `/api/suppliers` · `/api/suppliers/quotes?category=&qty=` | Quotes are fetched in parallel with an 800 ms deadline |
| GET | `/api/analytics/summary` | Spend by category, counts by status, LLM and cache stats |
| POST | `/mcp` | MCP: `initialize`, `ping`, `tools/list`, `tools/call` |

Errors are RFC 7807 `application/problem+json`, with stable `type` URIs such as `.../problems/stale-version` or `.../problems/incomplete-intake`. An agent can branch on the type without parsing the message.

### MCP (agent-facing)
Tools: `create_purchase_request(text, requester, idempotencyKey?)`, `get_request_status(id)`, `list_pending_approvals()`, `recommend_suppliers(category, quantity)`.

Connect Claude Code while the app is running:
```bash
claude mcp add --transport http procureiq http://localhost:8080/mcp
# then ask: "Use procureiq to raise a request for 10 office chairs in Pune within 3 weeks at 12k each, requester asha"
```
For Claude Desktop, add it as a remote/HTTP MCP server, or bridge it with `npx mcp-remote http://localhost:8080/mcp`.

With curl:
```bash
curl -s localhost:8080/mcp -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_pending_approvals","arguments":{}}}'
```

---

## 5-minute demo script

1. **Context (30s).** "Merlin Intake turns requests into procurement actions. This is a small version that shows how I build an AI feature properly in Java."
2. **Happy path (90s).** Click the **Laptops · ₹20L** chip.
   - The preview shows the extracted fields, the `LLM` badge (or `RULES`), ₹20,00,000 routed to **FINANCE**, and the top 3 suppliers with reasons. Northstar carries a **Late delivery risk** flag.
   - Click **Live quotes**: quotes come back in parallel and slow suppliers are dropped at 800 ms.
   - Submit. The drawer shows the audit trail.
   - Then click **Markers · auto** and submit. It is auto-approved by the policy engine, with the reason recorded in the audit trail.
3. **Guardrail (45s).** Tick **Force rule-based parser** and analyze the same text. The `RULES` badge appears and the result is the same. "The LLM is an input parser, not the decision maker. Its output is validated against the schema, the enum and the date, and it can't invent a budget."
4. **Concurrency (45s).** Open the app in two tabs and click **Approve** on the same request in both. The second tab gets a 409 toast: "updated by someone else, refreshed". Explain `@Version` plus `expectedVersion`.
5. **Agent-facing (60s).** From Claude Code, call `create_purchase_request` over MCP, click **Refresh**, and the request appears on the board. "Same service layer, AI-consumable API. This is what I did at Visa with the remediation MCP server."
6. **Close (30s).** Cover what's next (below) and how it was built: Claude CLI, phase by phase, tests with every phase, a commit per phase, and `docs/AI_LOG.md`.

---

## Design decisions (and the questions they answer)

- **Validating LLM output.** The system prompt carries the JSON schema, today's date (so "by 15 Oct" resolves), the category enum, and "null for unknown, never invent a budget", plus 2 few-shot examples. Then Java validates the result: parseable JSON, category in the enum, quantity between 1 and 100000, a date not in the past, and positive money. A budget with no digit anywhere in the text counts as invented and is rejected. Any failure falls back to the rules parser.
- **Sampling.** Current Claude models don't accept `temperature`, so the Anthropic client uses `effort: low` and a strict prompt. The OpenAI-compatible client uses `temperature: 0`. `max_tokens` leaves room for the model's thinking. A refusal or truncation counts as a failure and falls back to rules.
- **Business rules are never delegated to the LLM.** Approval level, supplier choice and risk flags are pure functions of validated inputs, which keeps them testable and auditable.
- **Cache.** `LruCache` is a HashMap plus a doubly linked list guarded by one `ReentrantLock`, with atomic hit/miss counters. A `get` mutates recency, so a read lock wouldn't be enough. The key includes today's date, because "next week" means something different tomorrow. Rule results are only cached when no LLM is configured, so a transient LLM outage doesn't pin the weaker answer.
- **Optimistic over pessimistic locking.** Approvals happen at human speed with low contention, and nothing should hold DB locks while a person thinks. `expectedVersion` gives a fast 409. `@Version` catches the true race, where two commits pass the check at the same moment. A test runs 6 concurrent approvals and exactly one wins.
- **Idempotency.** A lookup by key comes first. On a race, the unique constraint lets exactly one insert win, and the loser catches `DataIntegrityViolationException` and returns the winner's row. This uses `TransactionTemplate`, because the exception has to be caught outside the failed transaction, and a `@Transactional` method called on the same object would bypass the proxy (the self-invocation pitfall).
- **Transactions.** The LLM call (up to 10 s) happens **before** the transaction opens, so it never holds a DB connection. The status change and its audit row commit together.
- **N+1.** `selectedSupplier` is `LAZY`, and the list, detail and pending queries use `JOIN FETCH`. Risk flags are a converter-backed column, not an `@ElementCollection`, which would need a second query per row. `open-in-view` is off, so lazy loading can't happen by accident in the web layer.
- **Parallel quotes.** A fixed pool plus `CompletableFuture.supplyAsync(...).completeOnTimeout(null, 800ms)`. Wall time is bounded by the deadline, not the sum of the latencies.

## What I'd do next
Split the intake, approval and supplier services. Publish `RequestApproved` events to Kafka for a PO service, using the outbox pattern for exactly-once hand-off. Add Keycloak/JWT with role-based approvals (the MANAGER/FINANCE levels map to roles). Move the cache to Redis so it works across instances. Use structured outputs (JSON-schema-constrained decoding) and embeddings to match free-text items to catalog SKUs. Build an evaluation set of about 50 labelled intake sentences to measure extraction accuracy per prompt version.

## Project layout
```
backend/   Spring Boot app: domain, repo, ai, service, web, mcp, config (+ tests)
frontend/  React + Vite UI (plain CSS)
docs/      PLAN.md (spec) · AI_LOG.md (how the AI-assisted build went)
```
