# Dellivery submission readiness

**Verdict: NOT READY TO SUBMIT as a verified official integration.** The public repository and hosted synthetic demo are accessible. Official TMS write-back and signed-in evaluator acceptance remain blocked. The account deadline is 27 December 2026 at 23:59 IST as reported by the owner. The owner handles the submission and walkthrough.

## Repository and live demo

- [Public repository](https://github.com/ParthDhote54/dellivery-ndr-resolution) on default branch [`competition/judge-access`](https://github.com/ParthDhote54/dellivery-ndr-resolution/tree/competition/judge-access). The branch link points to the current submission documentation. The exact release SHA is visible in its branch history.
- [Hosted synthetic service](https://dellivery-ndr-resolution.onrender.com/ui/index.html), deployment `dep-dcoca7mc6qcc73fogin0`, application commit `6fab9063035ed136b06ee083948286a33cfba827`. The subsequent submission changes are documentation and an environment template. No application redeployment is required.
- Choose **Operations** or **Customer Chat** and supply the same competition code privately issued with the submission. The desk is read-only. Customer Chat opens an isolated 30-minute case. [Judge guide](docs/judge-guide.md)

## Release gates

| Release gate | Status | Evidence |
| --- | --- | --- |
| Public GitHub repository | PASS | Repository visibility and anonymous page verified. |
| Correct default branch | PASS | GitHub identifies `competition/judge-access`. |
| Complete accessible Git history scanned | PASS | All fetched and local refs and their reachable commits, including deleted historical file versions. |
| No unresolved credential exposure | PASS | No confirmed real credential or customer data exposure in scanned source and build artifacts. |
| `.env.example` complete | PASS | Local, controlled and hosted settings are documented with safe placeholders and disabled defaults. |
| README complete | PASS | Top-level judge instructions, setup, capability and evidence links. |
| Architecture documentation complete | PASS | Boundaries, authorization, recovery and trade-offs in [architecture](ARCHITECTURE.md). |
| Architecture diagrams validated | PASS | Six Mermaid diagrams rendered. |
| Database ER diagram validated | PASS | Checked against 20 application tables and 23 PostgreSQL foreign keys. |
| Accurate AI usage disclosure | PASS | Human ownership, assisted work, evidence and limits in [AI_USAGE.md](AI_USAGE.md). |
| Operations judge access | PASS | Fresh read-only login, masked case view, denied mutation and revoked session. |
| Customer Chat judge access | PASS | Fresh isolated sessions, four language selections, consent checks, verified booking, STOP and handoff. |
| Fresh browser verification | PASS | Separate Edge contexts on the public hosted URL. |
| Regression tests | PASS | 161 Java/PostgreSQL tests, local browser suite, frozen evaluation and frontend checks passed. |
| Security and policy tests | PASS | Unit, scoped hosted and browser checks. See exact scope below. |
| CI verification | BLOCKED | No GitHub Actions workflows or checks exist for this repository baseline. The manual release was verified separately. |
| Live deployment verification | PASS | Render reports exact application SHA and browser journeys passed. |
| Competition requirements | BLOCKED | Official TMS attribution, signed-in evaluator and same-day scheduling rules remain unverified. |

## Security audit

Gitleaks 8.30.1 and a supplemental blob scan found no confirmed infrastructure credential, active judge code or raw customer data in reviewed content. The Gitleaks match is an invented redaction sentinel in a privacy unit test. [Sanitized security audit](docs/security-audit.md)

## Verification and business outcome boundaries

The current browser checks used independent hosted synthetic contexts. Both portals accepted the authorized code and rejected incorrect credentials or purpose. Operations showed 33 synthetic cases and opened a masked case’s detail. Customer Chat verified greeting, four language selections, COD and unrelated questions, an isolated handoff, material correction, stale confirmation rejection, a verified booking, replay handling and quiet STOP. Console and non-login response checks exposed no observed credentials. Staff mutation and other reason-specific action checks are covered by controlled tests and by the separately dated hosted synthetic release evidence.

The current frozen run matched **300/300** policy outcomes with zero unsafe scores and zero execution errors. Inputs and gold were unchanged. Fifteen sample STOP acknowledgements differ from the quiet safety policy. Earlier hosted simulator evidence established one effect per tested reattempt, address, prepaid mode, return and opt-out scenario. Real reattempt success, actual RTO reduction and realized cost per rescue require production data. RTO below 24%, reattempt success over 70%, median resolution below two hours and ₹10 per rescue remain targets. [Verification record](docs/verification.md) · [Business measurement definitions](docs/business-impact.md) · [55 criteria](docs/acceptance-55.csv)

### Current regression

The complete retry on isolated PostgreSQL 17.12 passed **118 Java unit tests and 43 PostgreSQL integration tests**, with zero failures, errors or skips. Frontend lint, TypeScript check, production build and clean-archive packaging with the Maven wrapper passed. The local Edge suite passed a seven-case intake, held inspection and read-back without replay, multilingual chat, corrected Tamil recap, two verified bookings, staff takeover and mobile layout. The initial foundation test still expected eight migrations. The corrected test requires nine successful migrations and checks that the original baseline and V9 retain their installation timestamps across restart. The initial run also encountered PostgreSQL connection failures after the local Docker engine became unavailable under system-drive space pressure. The retry ran on standalone PostgreSQL on the workspace drive. The browser harness now waits for the selected server-side language and accepts the documented Hindi identity response variants. The admin and customer application code is unchanged from the hosted SHA.

## Remaining dependencies

- Organizer-approved exclusive TMS fixtures, attempt and contact identity, request-attributable authoritative effect history, and permission before official mutations.
- Signed-in evaluator access, key lifecycle, error and quiet response behavior, and cold-start timing contract.
- Written IST same-day cutoffs and capacity rules. Official same-day remains closed.
- The owner verifies signed-in fields, shares the competition code through the private submission channel and handles the entry personally.
