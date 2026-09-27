# ProcureIQ build plan (extract of procureiq-plan.md §3–§4)

## 3. MVP scope

**Must (Day 1)**
- Free-text intake → preview (extracted fields, missing fields, supplier ranking, policy result, flags, "LLM"/"RULES" badge)
- Submit request (Idempotency-Key header) → saved with status + approval level; AUTO requests approved immediately
- Requests list, approve/reject/issue-PO with version check (409 on conflict), audit timeline
- LLM extraction (Anthropic **or** OpenAI/Azure-compatible, set in config) + rule-based fallback + LRU cache
- Seeded suppliers (about 12 across 5 categories)
- Tests: extractor, policy, LRU cache, concurrent approval (one wins, one gets 409), idempotency
- README with a run command and a 5-minute demo script

**Should (Day 2, if time)**
- MCP endpoint `POST /mcp` (initialize, tools/list, tools/call) + demo it from Claude Desktop/Claude CLI
- Parallel supplier quotes with `CompletableFuture` + timeout
- Analytics card: spend by category, count by status, cache hit rate
- Dockerfile + docker-compose (app + Postgres profile)

**Won't:** auth/SSO, multiple microservices, Kafka, email notifications, deployment to cloud. Say in the demo: "Out of scope for the MVP; this is how I'd add them" (see §8).

---

## 4. Architecture

```
React (Vite)  ──REST──►  Spring Boot 3.3 / Java 21  ──JPA──►  H2 (dev) / Postgres (profile)
                              │
                              ├─ IntakeExtractionService ──► LlmClient (Anthropic | OpenAI-compatible)
                              │        └─ RuleBasedIntakeExtractor (fallback) + LruCache
                              ├─ SupplierRecommender + QuoteService (ExecutorService fan-out)
                              ├─ PolicyEngine (deterministic rules)
                              ├─ PurchaseRequestService (@Transactional, state machine, audit)
                              └─ McpController (JSON-RPC 2.0) ── same services, agent-facing
```

**Package layout** `com.ullas.procureiq`: `domain`, `repo`, `ai`, `service`, `web`, `mcp`, `config`.

### Data model
- **Supplier**: id, name, category, rating (0–5), preferred, avgDeliveryDays, typicalUnitPrice, city
- **PurchaseRequest**:
  - Identity and concurrency: id, **@Version version**, **idempotencyKey (unique)**
  - Request details: rawText, itemDescription, category, quantity, estimatedUnitPrice, totalAmount, neededBy, location, requester
  - Workflow and results: status, approvalLevel, selectedSupplier (**ManyToOne LAZY**), riskFlags, extractedBy (LLM/RULES), createdAt, updatedAt
- **AuditEvent**: requestId, fromStatus, toStatus, actor, note, at (append-only, written in the same transaction)

### State machine
`PENDING_APPROVAL → APPROVED | REJECTED`, `APPROVED → PO_ISSUED`. Terminal: REJECTED, PO_ISSUED.
All changes go through `PurchaseRequest.transitionTo()`. An illegal move throws `IllegalStateException` and returns 409.

### Policy rules (deterministic)
- Total below ₹1L → AUTO. ₹1L–₹10L → MANAGER. Above ₹10L → FINANCE. Thresholds live in `application.yml`.
- `PRICE_ABOVE_MARKET` if unit price is more than 1.2× the supplier's typical price
- `LATE_DELIVERY_RISK` if today + supplier.avgDeliveryDays is after neededBy
- `NON_PREFERRED_SUPPLIER`, and `BUDGET_MISSING` (in that case, use the supplier's typical price)

### Supplier score
rating×10 (max 50) + preferred 20 + on-time delivery 20 + under-budget 10. Return the top 3 with reason strings.

### REST API
| Method | Path | Notes |
|---|---|---|
| POST | `/api/intake/preview` | `{text}` → extraction + suppliers + policy (no save) |
| POST | `/api/requests` | `{text, requester, supplierId?}`, header `Idempotency-Key` |
| GET | `/api/requests` | list (JOIN FETCH supplier to avoid N+1) |
| GET | `/api/requests/{id}` | detail |
| POST | `/api/requests/{id}/approve` · `/reject` · `/issue-po` | `{actor, note, expectedVersion}` → 409 on stale version |
| GET | `/api/requests/{id}/audit` | timeline |
| GET | `/api/suppliers`, `/api/suppliers/quotes?category=&qty=` | quotes fetched in parallel |
| GET | `/api/analytics/summary` | spend by category, status counts, cache stats |
| POST | `/mcp` | JSON-RPC: `initialize`, `tools/list`, `tools/call` |

Errors use Spring `ProblemDetail` (RFC 7807). Swagger UI is at `/swagger-ui.html`.

### LLM extraction design (your prompt/context-engineering story)
- **System prompt:** role ("procurement intake parser"), **today's date** (so "by 15 Oct" resolves correctly), the allowed category enum, the exact JSON schema, "return JSON only, null for unknown, never invent a budget", and 2 few-shot examples.
- **Call settings:** temperature 0, max_tokens ~400, 10s timeout.
- **Validation:** parse with Jackson. Quantity must be > 0, the category must be in the enum, and the date can't be in the past. If validation fails or the call errors or times out, use the rule-based extractor and set source=RULES.
- **Caching:** `LruCache<String, ExtractedIntake>` (your own HashMap + doubly linked list, thread-safe with a `ReentrantLock`, capacity 200), keyed by normalized text. It saves tokens and latency on repeats. Track hits and misses.
- **Config:** `procureiq.llm.provider=none|anthropic|openai`, `api-key`, `model`, `base-url` (the OpenAI-compatible option also covers Azure OpenAI, which is what Zycus uses).

### MCP tools (agent-facing)
`create_purchase_request(text, requester)`, `get_request_status(id)`, `list_pending_approvals()`, `recommend_suppliers(category, quantity)`. Each one has a JSON input schema and returns `content:[{type:"text", text:<json>}]`. It reuses the same service layer, which is your point that "the UI and agents share one API surface."

### Frontend (React + Vite, one screen with 3 panels)
1. **Intake:** textarea + 3 sample-prompt chips → "Analyze" → preview card (fields, missing-field warnings, LLM/RULES badge, flags as chips, top-3 suppliers with reasons) → "Submit".
2. **Requests board:** table with status chips and Approve/Reject/Issue PO buttons. It sends `expectedVersion`; on 409 it shows "someone else updated this, refreshed".
3. **Detail drawer:** audit timeline + analytics card.

The Vite dev server proxies `/api` to `:8080`. Build output goes to `backend/src/main/resources/static`, so a single JAR serves everything.

---

