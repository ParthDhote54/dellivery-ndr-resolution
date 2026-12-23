# Verification record

24 December 2026 IST. Code snapshot `5c27ed59125db092ac48bb4bc2dbb572d532726e`. The same code was compiled and tested from a clean local Git clone, using the Maven wrapper, Java 21, PostgreSQL 17.12 and the locked npm frontend dependencies. Current documentation-only updates retain that code snapshot.

| Scope | Observed result |
|---|---|
| Unit suite | 23 tests passed; no failures, errors or skips |
| PostgreSQL and controlled HTTP integration | 37 tests passed; no failures, errors or skips |
| Frontend | ESLint, strict TypeScript check and Vite build passed |
| Synthetic independent checks | 24 hand-authored interpretation cases and bounded projection checks in `Phase5ReaderChallengeTest`; 12 fixture contract cases in `ReaderContractTest` |
| Security and recovery | Actual PostgreSQL and loopback scripted tests cover current consent, correction, duplicate requests, STOP races, lost replies, bounded rate control, owner fencing, process replacement and scoped grants |
| Hosted synthetic test | Dedicated synthetic tenant, seven fixtures, authenticated operator and scoped customer journeys, independently counted effect ledger and persistence across restart |

Reproduce using [README](../README.md). The clean local check ran `mvnw.cmd -B -ntp -Ppostgres-it clean verify` with dedicated disposable databases; npm was installed from the lockfile with lifecycle scripts disabled. External inference in the application, official mutations and public evaluator remain disabled. Private pilot inputs, labels, per-case results, credentials and internal audits are deliberately excluded. The local tests establish controlled behavior within their scope. Actual hosted TLS, official courier-effect attribution, real outreach and mature comparable delivery/RTO measures require separate evidence. Signed-in contest eligibility and evaluator timing still require organizer confirmation.
