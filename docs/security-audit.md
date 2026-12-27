# Submission security audit

## Scope and result

Gitleaks 8.30.1 checked all locally accessible refs, including every advertised GitHub head after fetch. The history scan used full commit traversal and redaction. A separate directory scan covered tracked files, files intended for this submission and the generated frontend. The supplemental scan inspected every distinct reachable blob by file path, including files removed in later commits. It also extracted text from the discovery PDF with pypdf 7.4.2. A history scan of all refs is required whenever this report is reproduced.

| Check | Result |
| --- | --- |
| Secret scanners | One Gitleaks rule match in `OutboundPrivacyAuditTest.java`, introduced at `32d3961585bb348fe35d4c5a7504839f45991d50`. It is the invented API-shaped value used to test privacy redaction. |
| Supplemental matches | Configuration placeholders, wrapper or redaction syntax, and deliberately synthetic unit and integration test fixtures. No confirmed infrastructure key, active participant token, judge code, database credential or raw customer record in scanned content. |
| Exposure handling | The test sentinel stays in the test. No real credential required revocation or rotation. Git history has been preserved. |
| Hosted checks | Wrong code and wrong-purpose credentials were rejected. Judge Operations has read-only scope. Chat issues separate case-scoped credentials and observed STOP affected only the selected case. Issued tokens were confined to the login response and authorized request headers in the browser checks. |

To reproduce the history scan, run `gitleaks git --redact=100 --log-opts="--all --full-history" .` after fetching the relevant heads and tags. Run the directory scan on a review copy of tracked, intended untracked and built frontend files. Save raw scanner outputs privately and report only rule IDs, paths and commit IDs for confirmed review items.

The audit covers the reachable repository, assembled public frontend and observed browser surfaces. It does not cover unadvertised or unreachable Git objects, infrastructure accounts or private customer evidence. Binary font assets were classified separately. Pattern-based scanning can miss an unknown credential format, and synthetic fixtures can resemble sensitive formats. The live judge code remains in private backend configuration and is provided separately to the authorized reviewer.
