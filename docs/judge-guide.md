# Judge walkthrough — Dellivery NDR Resolution

**Live synthetic demo:** [Open the application](https://dellivery-ndr-resolution.onrender.com/ui/index.html).

The application is designed to recover failed deliveries through bounded multilingual conversation and verified, consent-bound courier instructions. It is a synthetic demonstration, not a connection to live customer shipments.

## Access

Use the competition demo access code shared separately through the authorized submission channel. The same code works in both portals; no account creation or manually issued participant token is required.

1. Select **Operations**, enter the competition code, and click **Connect**. This opens the read-only judge dashboard. Inspect the queue, case statuses, masked evidence timeline, action/verification details and operational measures.
2. Return to the entry screen and select **Customer chat**. Enter the same code and click **Connect**. A new isolated synthetic case and a separate case-bound credential are provisioned. Each customer session lasts 30 minutes; use the same code to start another fresh conversation when necessary. Code availability is configured through 31 January 2027 IST, subject to service availability and authorization.
3. Sign out or close the session when finished. Use invented data only.

The read-only Operations view shows the shared synthetic queue and cannot alter cases. Judge customer cases are isolated from that queue: a chat action or STOP will not change the shared dashboard or other judges' sessions. Do not expect a judge chat action to appear in the shared Operations queue. Staff-only controls require separate authorization. The demo may take time to wake on its free hosting plan.

## Suggested evaluation

- Start with a greeting, ask why delivery failed, and examine the offered next steps.
- Choose a permitted future date and window. Change the window before confirming, then confirm the exact current recap; obsolete consent must not be actionable.
- Change the response language (English, Hindi, Hinglish or Tamil) and check that the conversation remains consistent.
- Ask an unrelated question or request more jokes: the specialist assistant should remain friendly but bounded.
- Use a fresh separate session for STOP; it should suppress the isolated contact without further chatbot messaging. No other judge's session should be affected.
- Test only the options supported by the case. Some business actions depend on case eligibility or brand policy. The shared Operations desk includes evidence from previously verified synthetic journeys.

No passwords, keys or tokens are published in the repository. Official TMS writes, official evaluator access and external Gemini inference remain disabled; the customer language engine is bounded and may fall back to clarifications. Today remains unavailable until the same-day IST cutoff policy is confirmed.

## Reviewer evidence

- [Verification record](verification.md): full prior regression, frozen evaluation, current judge-access checks and limitations.
- [55-criterion status matrix](acceptance-55.csv): last reconciled full-mission status, before the separate judge access release.
- [Business impact assessment](business-impact.md): measured synthetic outcomes vs. pilot goals.
- [System architecture](architecture.md) and [local reproduction](../README.md).
