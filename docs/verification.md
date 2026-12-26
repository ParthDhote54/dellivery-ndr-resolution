# Verification record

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
