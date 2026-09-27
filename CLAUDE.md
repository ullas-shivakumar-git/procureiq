# ProcureIQ: working rules for Claude CLI

AI procurement intake copilot (a mini "Merlin Intake"). Full spec: `docs/PLAN.md`.

## Stack
- Backend: Java 21, Spring Boot 3.3, Maven (`backend/`), H2 by default, Postgres via `postgres` profile
- Frontend: React + Vite (`frontend/`), plain CSS, no UI library. `npm run build` outputs to `backend/src/main/resources/static`
- LLM: `procureiq.llm.provider=ollama|openai|none`. Default is a free local model via Ollama (qwen2.5:3b). `openai` = any OpenAI-compatible API incl. Azure OpenAI. Tests pin `none`.

## Package layout (`com.ullas.procureiq`)
`domain` entities + enums · `repo` Spring Data · `ai` extraction (LLM + rules + LRU cache) · `service` business logic ·
`web` REST controllers + DTOs + error handling · `mcp` JSON-RPC endpoint for agents · `config` wiring + seed data

## Rules
- Tests for every service. Run `./mvnw test` in `backend/` before committing.
- No Lombok. Records for DTOs/value objects.
- Business rules (policy, approvals, state transitions) are deterministic Java and are never delegated to the LLM.
  The LLM only turns free text into a candidate `ExtractedIntake`, which is validated before use.
- Entities never leave the service layer; controllers return DTOs. `open-in-view` is off.
- All status changes go through `PurchaseRequest.transitionTo()` and write an `AuditEvent` in the same transaction.
- Commit after each phase.
