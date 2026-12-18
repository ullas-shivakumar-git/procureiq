# ProcureIQ: AI procurement intake copilot

[![CI](https://github.com/ullas-shivakumar-git/procureiq/actions/workflows/ci.yml/badge.svg)](https://github.com/ullas-shivakumar-git/procureiq/actions/workflows/ci.yml)

ProcureIQ turns a plain-language purchase request into a policy-checked, auditable purchase request, and exposes the same workflow to AI agents over MCP. A requester writes what they need:

> *Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh*

ProcureIQ then:

1. **Parses the text.** A **free local LLM** (`qwen2.5:3b` via Ollama; no API key, no cost) turns the text into a structured request. The same client also works with any OpenAI-compatible API (OpenAI, Azure OpenAI, Groq, OpenRouter). The output is **validated**, then **cross-checked** against a deterministic rule parser, which owns the tokens it can parse exactly (money, dates, cities). If the LLM is down or its output fails validation, the rule parser takes over completely.
2. **Applies approval policy.** Policy is deterministic Java: below ₹1L is **AUTO**, ₹1L–₹10L goes to a **MANAGER**, above ₹10L goes to **FINANCE**.
3. **Ranks suppliers.** It returns the top 3 with a reason for every point, and can fetch **live quotes in parallel** with a deadline.
4. **Flags risks:** price above market, late-delivery risk, non-preferred supplier, missing budget.
5. **Runs an approval workflow with roles.** The server decides who you are from a bearer token, never from the request body. Managers decide manager-level requests, Finance decides any, Buyers issue POs, and **nobody approves their own request**. The rules are enforced in the service layer, so REST and MCP get the same ones. The state machine uses **optimistic locking** (`@Version`, stale actions return 409), an **audit trail** written in the same transaction, and **idempotent** creates.
6. **Exposes the same service layer to AI agents** through an **MCP endpoint** (`POST /mcp`, JSON-RPC 2.0) and an OpenAPI description.
7. **Answers policy questions with cited sources** (Postgres mode). Retrieval-augmented search over 20 synthetic policies and supplier contracts, using pgvector embeddings and Postgres full-text search fused with Reciprocal Rank Fusion. It is available to agents as the `search_policy` MCP tool and to people as an **Ask policy** panel. When nothing is close enough, it says so instead of guessing.

It runs with **no API key and no internet**. The UI shows an `LLM` badge when the model parsed the request and a `RULES` badge when the fallback parser did.

```
React (Vite)  ──REST──►  Spring Boot 4.1 / Java 21  ──JPA──►  H2 (default) / Postgres + pgvector (profile, Flyway)
                              │
                              ├─ IntakeExtractionService ──► LlmClient (OpenAI-compatible: Ollama | OpenAI | Azure | Groq)
                              │        ├─ IntakeReconciler (rules own money/dates/cities; LLM owns item/quantity)
                              │        └─ RuleBasedIntakeExtractor (fallback) + LruCache
                              ├─ SupplierRecommender + QuoteService (ExecutorService + CompletableFuture fan-out)
                              ├─ PolicyEngine (deterministic rules)
                              ├─ PurchaseRequestService (transactions, state machine, audit, idempotency)
                              ├─ PolicyRetriever (pgvector + full-text, RRF) ◄── PolicyIngestor ◄── EmbeddingClient (nomic-embed-text)
                              │        └─ PolicyAnswerService (LLM answer, citations checked in Java, amounts via PolicyEngine)
                              └─ McpController (JSON-RPC 2.0) ── same services, agent-facing
```

---

## Run it

### Prerequisites
- JDK 21. `JAVA_HOME` must point to it.
- Node 18+, needed only to rebuild the UI.
- Maven isn't needed; the project ships `./mvnw`.
- For the LLM: [Ollama](https://ollama.com) and `ollama pull qwen2.5:3b` (1.9 GB, free). Without it, the app still works on the rule parser.
- For policy search: Docker (for Postgres with pgvector) and `ollama pull nomic-embed-text` (274 MB, free).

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
| http://localhost:8080/h2-console | DB console, only with `PROCUREIQ_H2_CONSOLE=true` (JDBC URL `jdbc:h2:mem:procureiq`, user `sa`, empty password) |

### Front-end dev mode (hot reload)
```bash
cd backend && ./mvnw spring-boot:run
cd frontend && npm run dev                          # http://localhost:5173, proxies /api and /mcp to :8080
```

### Docker
The container uses the host's Ollama through `host.docker.internal`.
```bash
docker compose up --build                                                   # H2
SPRING_PROFILES_ACTIVE=postgres docker compose --profile postgres up --build # Postgres 16 + pgvector, policy search on
docker compose down                                                         # stop (add -v to drop Postgres data)
```
Flyway now owns the Postgres schema. A Postgres volume from before that holds only demo data and has no migration history, so reset it once with `docker compose --profile postgres down -v`.

To run the app from the jar against Compose's Postgres instead:
```bash
docker compose --profile postgres up -d postgres
cd backend && SPRING_PROFILES_ACTIVE=postgres ./mvnw spring-boot:run
```

### Policy search (RAG)
On in the `postgres` profile, off in the default H2 mode (the `search_policy` tool is then not listed).

- **Documents.** `backend/src/main/resources/policies/`: 12 supplier contracts (one per seeded supplier: delivery, late penalty, warranty, payment, exit terms) and 8 policies (approval limits, preferred suppliers, urgent purchases, software licences, furniture, returns, splitting orders, supplier onboarding). **All are synthetic, written for this demo.** A unit test checks that the approval-limits document says the same as `application.yml`, so the text and the code can't drift apart.
- **Ingestion.** At startup, in the background: each file is hashed and skipped if unchanged, split into one chunk per `##` section (longer sections into 300-word windows with 40 words of overlap), and embedded with `nomic-embed-text` through Ollama's OpenAI-compatible `/v1/embeddings` (768 numbers per chunk, with the `search_document:` / `search_query:` prefixes the model expects). Embedding happens before the transaction opens, and each document's rows are replaced in one transaction. If Ollama is down, the app still starts and keeps what is stored. First run on this laptop: 20 documents in 36 s; later runs about 0.1 s.
- **Retrieval.** The default (`vector`) ranks chunks by cosine similarity in one SQL query. `hybrid` takes the top 20 by cosine similarity and the top 20 by full-text rank, and merges them with Reciprocal Rank Fusion. It is kept as an option because it did not beat vector search on the evaluation below. Keywords are ORed, and amounts are rewritten to one spelling first ("₹10L", "Rs 10,00,000" → "10 lakh"), because Postgres reads "10L" and "10,00,000" as different tokens. There is no vector index on purpose: the 124 chunks are scanned exactly in milliseconds, and an HNSW index pays off only at tens of thousands of chunks. `PROCUREIQ_RAG_MODE=keyword|vector|hybrid` switches the retriever for comparison.
- **"Not covered".** Decided on the best cosine similarity, never on a fused score, which only reflects rank. The cut-off (`PROCUREIQ_RAG_MIN_SIMILARITY`, 0.64) was chosen on the 30 tuning questions. It was the only value that got all 30 right: the highest off-topic question scored 0.632 and the lowest answerable one 0.649. That margin is thin, and the held-out set shows it (see below).
- **Answers.** `POST /api/policy/ask` sends the numbered sections to the LLM, which must reply with the numbers it used. Java rejects the whole answer if it cites a number that wasn't sent. For a question with an amount, `PolicyEngine` computes the approval level and the model is given that result. Left to itself, `qwen2.5:3b` routed a 12 lakh order to a manager instead of finance. With the LLM off, the panel shows the matching sections without a written answer.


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

Measured on this laptop (CPU only) on **50 labelled sentences, 201 fields**: the original 13, plus 37 added later and committed before any run (Hinglish, typos, two items in one request, requests with no quantity, more units and number words):

| Extractor | Fields correct | Median latency |
|---|---|---|
| Rules only | 190/201 (95%) | ~20 ms |
| **qwen2.5:3b + rules cross-check** | **192/201 (96%)**; the LLM answered 42/50, and 8 fell back to rules | ~11 s |

What it still gets wrong:
- The 3B model invents `quantity: 1` when a request gives no quantity (3 of 5 such sentences).
- It keeps the typo "Chenai" as a city, because the rule parser only owns cities it can spell, and in the same sentence it read 100 reams as 350.
- When the model's answer fails validation and the rules take over, number words are lost: "twenty five" became 20 and "fifteen" became nothing.

On the first 13 sentences, the cross-check had scored 55/55 (100%) and the model alone 38/44 (86%). The bigger set is the honest number. I wrote all 50 sentences myself, so treat this as a regression check with its sample size, not a benchmark.

### Measure policy search
With the app running in the postgres profile:
```bash
python scripts/eval_retrieval.py                 # scores the mode the app runs in (PROCUREIQ_RAG_MODE)
python scripts/eval_retrieval.py --sweep         # with PROCUREIQ_RAG_MIN_SIMILARITY=0: choose the not-covered cut-off
```
`scripts/retrieval_questions.json` holds 40 labelled questions, committed before any tuning: 20 answered by one section, 8 that need two, and 12 the documents don't cover. 30 are for tuning and 10 are held out. Labels are `slug#section`, which survive re-ingestion.

Measured on this laptop (CPU only, `nomic-embed-text`, cut-off 0.64, all 40 questions; latency is 100 calls after warm-up, embedding included):

| Mode | Recall@5 | MRR | Decline rate (12 uncovered) | False declines (28 answerable) | p95 latency |
|---|---|---|---|---|---|
| Keyword only | 88.9% | 0.759 | 16.7% | 0% | 32 ms |
| **Vector only** (default) | **97.2%** | **0.938** | 83.3% | 0% | 267 ms |
| Hybrid (RRF) | 94.4% | 0.929 | 83.3% | 0% | 266 ms |

- **Hybrid did not beat vector,** so vector is the default. The gap is one labelled section out of 36, well within noise for a set this size. Keyword-only is fast but ranks worse, and it can't tell "not covered" at all.
- **Held out (10 questions):** vector found every labelled section (Recall@5 100%, MRR 0.893) and wrongly declined nothing, but declined only 1 of the 3 uncovered questions. So the "not covered" cut-off is the weak spot: it is tuned on 9 off-topic questions and doesn't generalise well.
- **Caveats:** 40 questions over 20 documents I wrote myself, so retrieval is easier than on real contracts. Treat these as regression numbers with their sample size, not a benchmark. CI reruns the evaluation on every push and fails if Recall@5 drops more than 5 points below `scripts/retrieval_baseline.json`.

### Tests
```bash
cd backend && ./mvnw test      # 133 tests: unit + Spring Boot integration. Tests pin provider=none, so no model is needed.
```
The Postgres tests (Flyway migrations, ingestion, the three retrieval queries, `search_policy`, `/api/policy/ask`) run on the `pgvector/pgvector:pg16` image with Testcontainers, using a word-hashing stand-in for the embedding model. Without Docker they are skipped and the rest still run. CI runs all of them on every push.

UI tests (Playwright, 8 tests: preview, submit, manager approval, wrong-role 403, self-approval 403, a stale tab's 409, a cited policy answer, a declined off-topic question), against a running app:
```bash
cd frontend && npx playwright install chromium && npm run e2e   # E2E_BASE_URL defaults to http://localhost:8080
```
The two policy tests skip themselves in H2 mode. CI runs all 8 in Postgres mode with the LLM off.

---

### AWS demo (Terraform, not applied)
`infra/aws/` describes a short-lived demo deployment: ECS Fargate for the app, RDS for PostgreSQL 16 (with pgvector) for data, an Application Load Balancer, and Secrets Manager for the database password, the API keys and random bearer tokens per user. The task runs with `PROCUREIQ_ALLOW_DEMO_TOKENS=false`, so it refuses to start with a `demo-` token. Ollama needs its own machine, so the cloud stack uses hosted OpenAI-compatible APIs: a chat model, and `text-embedding-3-small` asked for 768 dimensions to fit the `vector(768)` column. Retrieval scores above were measured with `nomic-embed-text`, so rerun `scripts/eval_retrieval.py` against a cloud deployment before quoting numbers for it.

```bash
cd infra/aws
cp terraform.tfvars.example terraform.tfvars        # API keys and your IP; git-ignored
terraform init && terraform apply                    # creates the stack, including an empty ECR repository
# build and push the image (from the repo root):
aws ecr get-login-password --region ap-south-1 | docker login --username AWS --password-stdin <ecr_repository_url host>
docker build -t <ecr_repository_url>:latest . && docker push <ecr_repository_url>:latest
aws ecs update-service --cluster procureiq --service procureiq --force-new-deployment --region ap-south-1
terraform output tokens_command                      # how to read the users' tokens
terraform destroy                                    # tear it all down after recording the demo
```
Check current prices in the AWS Pricing Calculator before applying: Fargate, RDS, the load balancer and Secrets Manager all bill by the hour or month. Without `certificate_arn`, bearer tokens travel over plain HTTP, so keep `allowed_cidrs` to your own IP.

## Roles and sign-in

Every `/api/**` and `/mcp` call needs `Authorization: Bearer <token>`. Tokens map to a user and role in configuration (`procureiq.security.users`, overridable with `PROCUREIQ_TOKEN_*` environment variables). Keycloak or any OIDC provider could replace the token filter without touching the rules, which only see a signed-in user and role.

| Demo user | Role | Token (laptop only) | May |
|---|---|---|---|
| asha | REQUESTER | `demo-asha-token` | raise, preview and view requests; ask policy |
| priya | MANAGER | `demo-priya-token` | also approve or reject **manager-level** requests |
| ravi | FINANCE | `demo-ravi-token` | also approve or reject **any** request |
| bala | BUYER | `demo-bala-token` | also issue POs for approved requests |
| claude | AGENT | `demo-agent-token` | raise and track requests over MCP, for a named employee; never approve |

- **Nobody approves their own request**, whatever their role. The check runs in `PurchaseRequestService.transition()`, so REST, MCP and anything added later get it.
- `actor` and `requester` in request bodies are ignored. Only an AGENT token may name the employee it acts for, and the audit trail then records "claude for asha".
- A wrong role is 403 with problem type `.../problems/forbidden`. A missing or unknown token is 401.
- `/mcp` rejects an unknown browser `Origin` with 403, as the MCP spec requires (DNS-rebinding protection). Command-line clients send no Origin and pass.
- The UI's **Acting as** menu lists the demo users from `GET /api/demo/users`, which is empty unless every token is a demo token. With `PROCUREIQ_ALLOW_DEMO_TOKENS=false`, startup refuses demo tokens.

## API

| Method | Path | Notes |
|---|---|---|
| POST | `/api/intake/preview` | `{text, forceRules?}` → extraction, missing fields, top-3 suppliers, policy. Nothing is saved. |
| POST | `/api/requests` | `{text, supplierId?}` + header `Idempotency-Key`. The requester is the signed-in user. Returns 201 on create; a replay returns 200 with `Idempotent-Replayed: true`. |
| GET | `/api/requests` | List of requests (one query, `JOIN FETCH` supplier) |
| GET | `/api/requests/{id}` | Detail |
| POST | `/api/requests/{id}/approve` · `/reject` · `/issue-po` | `{note?, expectedVersion?}`. 403 for the wrong role or your own request; 409 on a stale version or an illegal transition. |
| GET | `/api/requests/{id}/audit` | Timeline |
| GET | `/api/suppliers` · `/api/suppliers/quotes?category=&qty=` | Quotes are fetched in parallel with an 800 ms deadline |
| GET | `/api/analytics/summary` | Spend by category, counts by status, LLM and cache stats |
| POST | `/api/policy/ask` | `{question}` → `{covered, answer, citations[], approval}`. 503 in H2 mode or when the embedding model is down. |
| GET | `/api/policy/status` | Whether policy search is on, its mode, and how many documents and sections are indexed |
| POST | `/mcp` | MCP 2026-07-28: `server/discover`, `tools/list`, `tools/call`. Older clients (2025-06-18, 2025-03-26, 2024-11-05): `initialize`, `ping`, `tools/list`, `tools/call` |

Errors are RFC 7807 `application/problem+json`, with stable `type` URIs such as `.../problems/stale-version` or `.../problems/incomplete-intake`. An agent can branch on the type without parsing the message.

### MCP (agent-facing)
**Protocol versions.** One endpoint serves both eras, chosen per request. A request whose `params._meta` carries `io.modelcontextprotocol/protocolVersion: 2026-07-28` gets the stateless revision:
- There is no handshake; `server/discover` describes the server.
- `MCP-Protocol-Version`, `Mcp-Method` and, on `tools/call`, `Mcp-Name` must match the body. A mismatch is 400 with code -32020.
- Every result carries `resultType: "complete"`, and `tools/list` adds `ttlMs` and `cacheScope`.
- An unknown method is 404 with -32601. An unsupported version is 400 with -32022 and the list of supported versions.

Anything else gets the `initialize` flow, unchanged, so current clients keep working.

Tools: `create_purchase_request(text, requester, idempotencyKey?)`, `get_request_status(id)`, `list_pending_approvals()`, `recommend_suppliers(category, quantity)`, and in Postgres mode `search_policy(question, doc_type?, top_k?)` → `{covered, results[{slug, title, section, text, similarity}]}`. Its description tells the agent to call it before answering any rule, limit or contract question, to cite title and section, and to say the policies don't cover it when `covered` is false.

Connect Claude Code while the app is running:
```bash
claude mcp add --transport http procureiq http://localhost:8080/mcp --header "Authorization: Bearer demo-agent-token"
# then ask: "Use procureiq to raise a request for 10 office chairs in Pune within 3 weeks at 12k each, for asha"
# or, in Postgres mode: "What is ErgoNest's late delivery penalty?"
```
For Claude Desktop, add it as a remote/HTTP MCP server with the same header, or bridge it with `npx mcp-remote http://localhost:8080/mcp --header "Authorization: Bearer demo-agent-token"`.

With curl:
```bash
curl -s localhost:8080/mcp -H 'Content-Type: application/json' -H 'Authorization: Bearer demo-agent-token' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_pending_approvals","arguments":{}}}'
```

---

## 5-minute demo script

1. **Context (30s).** "ProcureIQ turns free-text requests into procurement actions. It shows how I build an AI feature properly in Java."
2. **Happy path (90s).** Click the **Laptops · ₹20L** chip.
   - The preview shows the extracted fields, the `LLM` badge (or `RULES`), ₹20,00,000 routed to **FINANCE**, and the top 3 suppliers with reasons. Northstar carries a **Late delivery risk** flag.
   - Click **Live quotes**: quotes come back in parallel and slow suppliers are dropped at 800 ms.
   - Submit. The drawer shows the audit trail.
   - Then click **Markers · auto** and submit. It is auto-approved by the policy engine, with the reason recorded in the audit trail.
3. **Guardrail (45s).** Tick **Force rule-based parser** and analyze the same text. The `RULES` badge appears and the result is the same. Then stop Ollama (or run with `PROCUREIQ_LLM_PROVIDER=none`); the app keeps working. "The LLM is an input parser, not the decision maker. Its output is validated, cross-checked by deterministic parsers, and it can't invent a budget. I measured it on 50 labelled sentences: 96% of fields with the cross-check, and the rules alone 95%."
4. **Roles and concurrency (60s).** Submit the laptops request as **asha**, then switch **Acting as** to **priya (manager)** and click **Approve**. You get a 403: it is a finance-level request. Switch to **asha** and try again: still 403, because it is her own request. Then, as **ravi**, open the app in two tabs and click **Approve** on the same request in both. The second tab gets a 409 toast: "updated by someone else, refreshed". Explain `@Version` plus `expectedVersion`.
5. **Agent-facing (60s).** From Claude Code, call `create_purchase_request` over MCP, click **Refresh**, and the request appears on the board. "Same service layer, AI-consumable API. This is what I did at Visa with the remediation MCP server."
6. **Close (30s).** Cover what's next (below) and how it was built: Claude CLI, phase by phase, tests with every phase, a commit per phase, and a log of the AI mistakes I caught.

---

## Design decisions (and the questions they answer)

- **Validating LLM output.** The system prompt carries the JSON schema, today's date (so "by 15 Oct" resolves), the category enum, and "null for unknown, never invent a budget", plus 2 few-shot examples. Then Java validates the result: parseable JSON, category in the enum, quantity between 1 and 100000, a date not in the past, and positive money. A budget with no digit anywhere in the text counts as invented and is rejected. Any failure falls back to the rules parser.
- **Sampling.** The client sends `temperature: 0`, `max_tokens: 400` and `response_format: json_object`, so the server constrains the output to valid JSON. A truncated answer (`finish_reason: length`), an HTTP error or a timeout counts as a failure and falls back to rules.
- **Rules cross-check (measured, not assumed).** The eval showed a free 3B model gets the language right but slips on arithmetic. It turned "within 3 weeks" into the wrong date, "1.2 crore" into 12 lakh, and "Gurugram" into "Bangalore", copied from a few-shot example. `IntakeReconciler` therefore splits ownership:
  - **Rules win** for tokens a regex parses exactly: money, dates, known cities, and keyword categories.
  - **The LLM wins** for item description and quantity ("twenty five", "30 of them"), and fills every gap.

  Each override is logged and counted (`ruleCorrections` in analytics). The design uses the LLM for the long tail and deterministic code for what must be exact.
- **Business rules are never delegated to the LLM.** Approval level, supplier choice and risk flags are pure functions of validated inputs, which keeps them testable and auditable.
- **Cache.** `LruCache` is a HashMap plus a doubly linked list guarded by one `ReentrantLock`, with atomic hit/miss counters. A `get` mutates recency, so a read lock wouldn't be enough. The key includes today's date, because "next week" means something different tomorrow. Rule results are only cached when no LLM is configured, so a transient LLM outage doesn't pin the weaker answer.
- **Optimistic over pessimistic locking.** Approvals happen at human speed with low contention, and nothing should hold DB locks while a person thinks. `expectedVersion` gives a fast 409. `@Version` catches the true race, where two commits pass the check at the same moment. A test runs 6 concurrent approvals and exactly one wins.
- **Idempotency.** A lookup by key comes first. On a race, the unique constraint lets exactly one insert win, and the loser catches `DataIntegrityViolationException` and returns the winner's row. This uses `TransactionTemplate`, because the exception has to be caught outside the failed transaction, and a `@Transactional` method called on the same object would bypass the proxy (the self-invocation pitfall).
- **Transactions.** The LLM call (up to 10 s) happens **before** the transaction opens, so it never holds a DB connection. The status change and its audit row commit together.
- **N+1.** `selectedSupplier` is `LAZY`, and the list, detail and pending queries use `JOIN FETCH`. Risk flags are a converter-backed column, not an `@ElementCollection`, which would need a second query per row. `open-in-view` is off, so lazy loading can't happen by accident in the web layer.
- **Parallel quotes.** A fixed pool plus `CompletableFuture.supplyAsync(...).completeOnTimeout(null, 800ms)`. Wall time is bounded by the deadline, not the sum of the latencies.

## What I'd do next
Split the intake, approval and supplier services. Publish `RequestApproved` events to Kafka for a PO service, using the outbox pattern for exactly-once hand-off. Replace the demo tokens with Keycloak or another OIDC provider; the role rules stay as they are. Move the cache to Redis so it works across instances. Use structured outputs (JSON-schema-constrained decoding) and embeddings to match free-text items to catalog SKUs.

## Project layout
```
infra/aws/ Terraform for an AWS demo deployment (ECS Fargate, RDS, ALB)
backend/   Spring Boot app: domain, repo, ai, service, policy, web, mcp, config (+ tests)
           resources/policies (synthetic documents) · resources/db/migration (Flyway, Postgres only)
frontend/  React + Vite UI (plain CSS)
scripts/   smoke test and evaluation scripts (standard-library Python)
```
