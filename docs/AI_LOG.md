# AI log: building ProcureIQ with Claude Code

How it was built: one phase at a time from `docs/PLAN.md`, with tests in each phase, `mvn test` before each commit, and one commit per phase (see `git log`). This log records what the AI got wrong or what needed a human-style check, and how each one was caught.

| # | What happened | How it was caught | Fix |
|---|---|---|---|
| 1 | The plan said "temperature 0" for the LLM call. Current Claude models reject sampling parameters with a 400. | Checked the current Anthropic API docs before writing the client, not from memory. | The Anthropic client uses `effort: LOW`, a strict prompt and validation. The OpenAI-compatible client keeps `temperature: 0`. |
| 2 | The Anthropic SDK's Kotlin and Jackson dependencies are pinned to older versions by Spring Boot's BOM (Kotlin 1.9.25, Jackson 2.17.2). That could fail at runtime even though it compiles. | Ran `mvn dependency:tree` after adding the SDK. | Added `AnthropicLlmClientTest`, which sends a real SDK request to a closed port and expects a clean `LlmException`, not a `NoSuchMethodError`. |
| 3 | The first draft of `preview()` was `@Transactional`. That would hold a DB connection during a 10-second LLM call. | Read the diff against the design rule "no LLM call inside a transaction". | Removed the annotation. Repository reads run in their own short transactions. |
| 4 | Integration tests named `*IT` were skipped by `mvn test`, because Surefire's default pattern only picks up `*Test`. | Noticed while checking which suites ran in the Surefire reports. | Added `**/*IT.java` to the Surefire includes. |
| 5 | The rule parser missed "20 markers … **at 60 each**": no ₹ sign and no lakh/k unit. The request was priced at the supplier's typical price (₹3,000 instead of ₹1,200). | Found by running the real app in a browser and via the API. The unit tests only covered prices with ₹ or units. | Added a `BARE_PER_UNIT` pattern ("at N each", "N per unit") plus tests. |
| 6 | A curl test from Git Bash on Windows stored `₹12,000` as `?12,000`. | Read the stored `rawText` back from the API. | Not an app bug: the shell sent non-UTF-8 bytes, while browsers and MCP clients send UTF-8. Fix 5 makes the parser robust to it anyway. |
| 7 | A cache keyed only on the text would serve a stale "next week" date the next day. | Design review of the cache key. | The key is `today + normalized text`. |

Rules I followed: write the test with the feature; never accept a multi-file change without reading it; when the AI's answer depends on a fast-moving API (LLM SDKs, model names), check current docs first.
