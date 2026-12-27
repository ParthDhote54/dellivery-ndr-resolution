# Verification record

## Judge access deployment — 27 December 2026 IST

The current hosted judge-access code revision is [`6fab9063035ed136b06ee083948286a33cfba827`](https://github.com/ParthDhote54/dellivery-ndr-resolution/tree/6fab9063035ed136b06ee083948286a33cfba827), deployment `dep-dcoca7mc6qcc73fogin0`. The release report records HTTP 200 readiness. This additive release was tested with **118 Java unit tests, seven hosted PostgreSQL integration tests, and a separate controlled evaluator/customer-scope integration check**. Frontend lint, TypeScript checking and production build passed. The hosted browser proof records success for the two portal entry flows, scoped independent customer sessions, quiet STOP isolation, shared desk containment and revocation. These checks are separate from the 160-test full regression and frozen-policy evaluation on the prior application revision described below. Do not attribute a full rerun of the earlier suite to the judge-access revision.

See the [judge walkthrough](judge-guide.md), [business impact assessment](business-impact.md), and [sanitized acceptance matrix](acceptance-55.csv). Credentials and raw private evidence are deliberately excluded.

## Prior full synthetic release — 27 December 2026 IST

The verified application revision is [`d1d0758e765bc587a23fddb7cdd8e3ac5f63038b`](https://github.com/ParthDhote54/dellivery-ndr-resolution/tree/d1d0758e765bc587a23fddb7cdd8e3ac5f63038b). Render deployment `dep-dcobp4uc6qcc73fn1ds0` was reported live with HTTP 200 readiness. The following results are from the final release verification; they describe the synthetic environment and do not establish live courier integration.

| Scope | Final release result |
|---|---|
| Java and PostgreSQL regression suite | 160/160 tests passed (118 unit, 42 PostgreSQL integration) |
| Frontend | ESLint, TypeScript check and production build passed |
| Frozen synthetic policy evaluation | 300/300 policy matches on the clean retry; expected results unchanged |
| Safety in that frozen run | Zero observed unsafe outcomes and zero execution errors |
| Hosted browser journeys | 6/6 passed; read-back verified simulated reattempt, address correction, prepaid mode change, return and opt-out; restricted-brand prepaid was blocked |
| Historical case integrity | All 27 prior case summaries preserved |
| Deployment and privacy | Existing Render Free service and Neon project preserved; participant Gemini inference, official writes and official evaluator access remain disabled |

The three previous Hinglish return cases without verified effects were fixed. The final frozen evaluation score is a **policy-outcome match**, not a claim of exact conversational transcript agreement: 15 STOP acknowledgement discrepancies remain documented under Lock 15. An earlier exact-candidate run scored 290/300 following PostgreSQL socket timeouts, with five execution errors and one unsafe score caused by a matching simulator return that remained HELD without verified read-back. A later retry stopped at 150 cases without a scored result. The final clean rerun used a fresh database and unchanged frozen inputs and expected results. The interrupted evidence is retained privately. The evaluation corpus and its private gold labels are not distributed in this repository.

The [hosted demo](https://dellivery-ndr-resolution.onrender.com/ui/index.html) demonstrates **simulated instruction effects**, not completed physical deliveries, collected payments, actual RTO reduction or realized savings. A production pilot and full FDE contract compliance remain unverified. The outstanding release gates are organizer-approved official TMS fixtures and effect-history attribution, the signed-in evaluator contract and access, and confirmed same-day IST slot cutoff rules. Consequently, official writes and evaluator access remain disabled. No personal competition submission is claimed.

## Reproduction

Use the [README](../README.md) on the verified revision. For the complete Java/PostgreSQL regression suite, run `mvnw.cmd -B -ntp -Ppostgres-it clean verify` against the documented fresh, disposable test databases. Use the locked frontend dependencies and the documented lint, type-check and build commands. The documented local controlled and hosted synthetic modes must not be treated as authority to invoke official write endpoints.

## Earlier verification baseline — 26 December 2026 IST

26 December 2026 IST. The hosted baseline `88c081ecd2b769d26b339cc47dae141a587bf853` was tested using the Maven wrapper, Java 21, PostgreSQL 17.12 and the locked npm frontend dependencies. Counts below identify that baseline. Use the commands below to rerun the current checkout.

| Scope | Observed result |
|---|---|
| Unit suite | 112 tests passed, zero failures, errors or skips |
| PostgreSQL and controlled HTTP integration | 39 tests passed, zero failures, errors or skips |
| Frontend | ESLint, strict TypeScript check and Vite build passed |
| Synthetic independent checks | 24 hand-authored interpretation cases and bounded projection checks in `Phase5ReaderChallengeTest`; 12 fixture contract cases in `ReaderContractTest` |
| Security and recovery | Actual PostgreSQL and loopback scripted tests cover current consent, correction, duplicate requests, STOP races, lost replies, bounded rate control, owner fencing, process replacement and scoped grants |
| Hosted synthetic evidence | Authenticated operator and participant scope, desk ownership, quiet STOP, and attributed simulator opt-out. Separate controlled database tests cover the four elective actions and restart. |

Reproduce using [README](../README.md). The clean local check ran `mvnw.cmd -B -ntp -Ppostgres-it clean verify` with dedicated disposable databases; npm was installed from the lockfile with lifecycle scripts disabled. External inference in the application, official mutations and public evaluator remain disabled. Private pilot inputs, labels, per-case results, credentials and internal audits are deliberately excluded. The local tests establish controlled behavior within their scope. Actual hosted TLS, official courier-effect attribution, real outreach and mature comparable delivery/RTO measures require separate evidence. Signed-in contest eligibility and evaluator timing still require organizer confirmation.
