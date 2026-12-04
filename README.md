# ProcureIQ: AI procurement intake copilot

A small version of Zycus's **Merlin Intake**. A requester writes what they need in plain language:

> *Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh*

ProcureIQ then:

1. **Parses the text.** A **free local LLM** (`qwen2.5:3b` via Ollama; no API key, no cost) turns the text into a structured request. The same client also works with any OpenAI-compatible API (OpenAI, Azure OpenAI, Groq, OpenRouter). The output is **validated**, then **cross-checked** against a deterministic rule parser, which owns the tokens it can parse exactly (money, dates, cities). If the LLM is down or its output fails validation, the rule parser takes over completely.
2. **Applies approval policy.** Policy is deterministic Java: below ₹1L is **AUTO**, ₹1L–₹10L goes to a **MANAGER**, above ₹10L goes to **FINANCE**.
3. **Ranks suppliers.** It returns the top 3 with a reason for every point, and can fetch **live quotes in parallel** with a deadline.
4. **Flags risks:** price above market, late-delivery risk, non-preferred supplier, missing budget.
5. **Runs an approval workflow.** The state machine uses **optimistic locking** (`@Version`, stale actions return 409), an **audit trail** written in the same transaction, and **idempotent** creates.
6. **Exposes the same service layer to AI agents** through an **MCP endpoint** (`POST /mcp`, JSON-RPC 2.0) and an OpenAPI description.

It runs with **no API key and no internet**. The UI shows an `LLM` badge when the model parsed the request and a `RULES` badge when the fallback parser did.

```
React (Vite)  ──REST──►  Spring Boot 3.3 / Java 21  ──JPA──►  H2 (default) / Postgres (profile)
                              │
                              ├─ IntakeExtractionService ──► LlmClient (OpenAI-compatible: Ollama | OpenAI | Azure | Groq)
                              │        ├─ IntakeReconciler (rules own money/dates/cities; LLM owns item/quantity)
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
- For the LLM: [Ollama](https://ollama.com) and `ollama pull qwen2.5:3b` (1.9 GB, free). Without it, the app still works on the rule parser.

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
The container uses the host's Ollama through `host.docker.internal`.
```bash
docker compose up --build                                                   # H2
SPRING_PROFILES_ACTIVE=postgres docker compose --profile postgres up --build # Postgres 16
docker compose down                                                         # stop (add -v to drop Postgres data)
```

### LLM settings
The default is **`ollama`**, a free local model with no key. Override it with environment variables, or put them in `.env` for Docker:

| Variable | Values |
|---|---|
| `PROCUREIQ_LLM_PROVIDER` | `ollama` (default, free, local), `openai` (any hosted OpenAI-compatible API, needs a key), `none` (rules only) |
| `PROCUREIQ_LLM_MODEL` | Default for Ollama: `qwen2.5:3b`. Any pulled model works, e.g. `llama3.1` (slower on CPU). |
| `PROCUREIQ_LLM_BASE_URL` | Default for Ollama: `http://localhost:11434/v1`. Groq: `https://api.groq.com/openai/v1`. For **Azure OpenAI**, the deployment URL including `?api-version=...`; the key is then sent as the `api-key` header. |
| `PROCUREIQ_LLM_API_KEY` | Only for `openai` |
| `PROCUREIQ_LLM_TIMEOUT` | Default `30s`. A 3B model on CPU answers in ~5–10 s. |

**On demo day,** set `OLLAMA_KEEP_ALIVE=1h` in Ollama's environment and restart Ollama. By default it unloads the model after 5 idle minutes, and the next request then pays a ~20–30 s cold load. The app warms the model up at startup and retries if that first load times out.

### Measure extraction quality
With the app running:
```bash
python scripts/eval_extraction.py            # current provider (LLM + rules cross-check)
python scripts/eval_extraction.py --rules    # rule parser only
python scripts/smoke_test.py                 # 23 end-to-end API/MCP checks, including a 6-way approval race
```

Measured on this laptop (CPU only, 13 labelled sentences; see `docs/AI_LOG.md`):

| Extractor | Fields correct | Median latency |
|---|---|---|
| Rules only | 53/55 (96%): misses "twenty five" and "ergonomic seating" | ~25 ms |
| qwen2.5:3b alone (first run, before the cross-check) | 38/44 (86%): date arithmetic, crore conversion, categories | ~6 s |
| **qwen2.5:3b + rules cross-check** | **55/55 (100%)** | ~6 s |

The set is small and I wrote it myself, so treat it as a regression check, not a benchmark.

### Tests
```bash
cd backend && ./mvnw test      # 85 tests: unit + Spring Boot integration (H2). Tests pin provider=none, so no model is needed.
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

## Project layout
```
backend/   Spring Boot app: domain, repo, ai, service, web, mcp, config (+ tests)
frontend/  React + Vite UI (plain CSS)
docs/      PLAN.md (spec) · AI_LOG.md (how the AI-assisted build went)
```
