# Architecture and recovery

The Java 21 Spring Boot application packages a React/TypeScript UI with a PostgreSQL authority. JDBC, Flyway and explicit transaction templates own persistence. Controllers authenticate and delegate. `ConversationPolicy`, `NaturalConversation`, `SchedulingPolicy`, `Language` and `ActionChoice` interpret bounded input; `Reschedule` owns consent, revision and dispatch. `Intake` stages feed observations; `CaseStore` and `Desk` read scoped case state; `BrandPolicies` narrows permitted behavior. `ParticipantSessions` binds customer identity to a case and the current recap. `EvaluatorController` uses the shared service. `TmsPort` separates official HTTP adaptation from controlled test authorities.

## Transaction boundary

1. Lock current contact, case and shipment state in consistent order. Capture current revision, authorization and canonical choice in durable storage. A changed choice invalidates consent.
2. Reserve quota and shipment effect identity. The persisted request key and exact body remain immutable. Stop or owner fencing before wire authorization cancels unsent work.
3. Perform network operations outside the SQL transaction. A possible send remains uncertain even when the response is lost. Never automatically recreate a key or replay an ambiguous write.
4. Read back shipment and attributable history independently. Verify the exact logical effect count and fields or retain a hold/incident. A matching slot alone is insufficient.
5. STOP is durable contact-scope suppression. Opt-out synchronization is separately recorded; outstanding remote effects do not clear local suppression. Reminders and humans must respect suppression.

The shared PostgreSQL budget reserves all TMS starts per credential fingerprint; local process ownership fences crash recovery. Hosted replacement cannot infer death from a missing ephemeral lock. Preserve unresolved reservations and effects until independently reviewed. No privileged recovery route bypasses policy.

## Configuration and security

The default profile exposes only health. The local controlled mode uses a loopback adapter and distinct synthetic grants. The hosted health profile requires verified TLS to PostgreSQL and separate migration/runtime roles. The optional hosted synthetic demo uses a dedicated tenant, seven base fixtures, and an opt-in append-only fixture batch. It uses expiring hashed operator grants, scoped customer tokens and same-origin requests. Hosted participant chat has no provider dependency. Official evaluator access remains off. Raw address is encrypted in intent and draft storage. Logs and the desk are masked.

The failure vocabulary distinguishes validation, rejection, uncertain dispatch, held reconciliation and verified effects. Process readiness reflects DB baseline and connection availability. A health response does not establish feed freshness or delivery outcomes. Preserve DB backups and stable protection keys; test restores privately, verify migrations and evidence counts, and fence old instances before rollout. No automatic schema reset or rollback to old suppression state.

For measurement definitions and proposed cohort analysis see [Discovery](docs/discovery.md). For hosted constraints see [Hosting](docs/hosting.md).

## Competition access and release boundary

The current [judge-access application revision](https://github.com/ParthDhote54/dellivery-ndr-resolution/tree/6fab9063035ed136b06ee083948286a33cfba827) adds a synthetic-only access flow. `HostedJudgeDemo` provisions separate credential scopes: Operations receives read-only `OPS_VIEW` access to the shared synthetic desk, while Customer Chat receives an expiring participant grant on a fresh, isolated synthetic tenant and case. Flyway V9 introduces isolation metadata and issuance accounting. The private competition code is supplied out of band; no credential is embedded here. Judge chat effects are intentionally separate from the shared queue.

Participant conversation is local and bounded; external model inference, official TMS writes and public official evaluator access remain disabled. Same-day delivery is gated pending confirmed IST cutoff policy. Verified simulator effects record courier instructions, not physical deliveries, payment receipts or actual RTO reductions.

See [judge walkthrough](docs/judge-guide.md), [verification and exact release revisions](docs/verification.md), [business impact](docs/business-impact.md), and the [public acceptance matrix](docs/acceptance-55.csv). The complete setup and reproduction instructions are in [README](README.md).
