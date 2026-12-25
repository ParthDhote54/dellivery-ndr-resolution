package com.dellivery.reschedule;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;

/**
 * Layer B — Conversation orchestrator wrapping deterministic Layer C authority and optional Layer A LLM.
 * Strict invariant: Layer A NEVER executes mutations, NEVER overrides STOP/consent/recap/verification,
 * and ALWAYS runs outside any SQL transaction.
 */
final class HybridConversationService {
    private static final Set<String> CONVERSATIONAL_STATUSES =
            Set.of("CONVERSATION", "CLARIFY", "REDIRECT", "HUMAN_OWNER", "POLICY_LIMIT");
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final Reschedule workflow;
    private final CaseStore cases;
    private final ConversationalLlm llm;
    private final SessionConversationMemory memory = new SessionConversationMemory();
    private final Clock clock;

    HybridConversationService(Reschedule workflow, CaseStore cases, ConversationalLlm llm, Clock clock) {
        this.workflow = workflow;
        this.cases = cases;
        this.llm = llm == null ? ConversationalLlm.DISABLED : llm;
        this.clock = clock;
    }

    boolean llmActive() { return llm.active(); }
    String providerName() { return llm.providerName(); }
    String modelName() { return llm.modelName(); }

    Reschedule.Reply handleCustomerTurn(UUID caseId, UUID commandId, String rawText, String sessionScope) {
        // 1. Always execute Layer C deterministic authority first (STOP, scope, consent, idempotency, effects).
        Reschedule.Reply deterministic = workflow.customerTurn(caseId, commandId, rawText, sessionScope);
        if (deterministic == null) {
            // STOP / suppressed contact: purge session memory immediately and never call Layer A.
            memory.clear(sessionScope);
            return null;
        }

        // 2. Skip Layer A if disabled, raw control command, or if Layer C produced an authoritative state transition.
        if (!llm.active() || rawText == null || !CONVERSATIONAL_STATUSES.contains(deterministic.status())) {
            return deterministic;
        }
        String lower = rawText.strip().toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("language ")) {
            Language selected = parseLangCommand(lower.substring("language ".length()).strip());
            if (selected != null) memory.setPreferredLanguage(sessionScope, selected);
            return deterministic;
        }
        if (lower.startsWith("confirm ")) {
            return deterministic;
        }

        // 3. Enforce strict pre-egress privacy boundary (never send PII, addresses, AWBs, tokens, or STOP).
        var sanitized = PrivacyRedactor.sanitizeForSyntheticDemo(rawText, false);
        if (sanitized.isEmpty()) {
            return deterministic;
        }

        // 4. Snapshot read-only authoritative context outside any write transaction.
        ConversationalLlm.TurnContext ctx;
        try {
            var row = cases.find(caseId);
            var latest = cases.latest(caseId);
            var currentChoice = cases.choice(row);
            String pendingSummary = (currentChoice != null && (latest == null || latest.revision() < row.revision()))
                    ? currentChoice.value().kind().name() + " (awaiting explicit confirmation, Rev " + row.revision() + ")"
                    : null;
            String verifiedSummary = (latest != null && "VERIFIED".equals(latest.state()))
                    ? latest.kind().name() + " recorded (Rev " + latest.revision() + "; live delivery/payment receipt NOT verified)"
                    : null;
            boolean canReattempt = !"CUSTOMER_REFUSED".equals(row.reason())
                    && !(latest != null && "VERIFIED".equals(latest.state()) && latest.kind() == ActionChoice.Kind.REATTEMPT);
            Language preferred = memory.preferredLanguage(sessionScope);
            Language baseLang = preferred != null ? preferred : (row.language() == Language.UNKNOWN ? Language.EN : row.language());
            Language effectiveLang = detectScriptLanguage(sanitized.get(), baseLang);
            ctx = new ConversationalLlm.TurnContext(
                    effectiveLang,
                    row.reason(),
                    row.epoch() > 0 ? "HUMAN" : "AUTOMATION",
                    pendingSummary,
                    verifiedSummary,
                    canReattempt,
                    cases.proposedDay(row, sessionScope),
                    LocalDate.now(clock.withZone(IST)),
                    memory.history(sessionScope),
                    sanitized.get()
            );
        } catch (RuntimeException unavailable) {
            return deterministic;
        }

        // 5. Invoke Layer A completely outside SQL transactions; fall back gracefully on any failure.
        var llmResult = llm.respond(ctx);
        if (!llmResult.ok() || llmResult.reply() == null || llmResult.reply().isBlank()) {
            String politeFallback = politeSmallTalkFallback(sanitized.get(), ctx.language());
            if (politeFallback != null) {
                return new Reschedule.Reply(deterministic.status(), deterministic.revision(), politeFallback);
            }
            return deterministic;
        }
        memory.append(sessionScope, sanitized.get(), llmResult.reply());
        return new Reschedule.Reply(deterministic.status(), deterministic.revision(), llmResult.reply());
    }

    void clearSession(String sessionScope) {
        memory.clear(sessionScope);
    }

    private static Language parseLangCommand(String code) {
        return switch (code) {
            case "hi", "hindi" -> Language.HI;
            case "hinglish" -> Language.HINGLISH;
            case "ta", "tamil" -> Language.TA;
            case "en", "english" -> Language.EN;
            default -> null;
        };
    }

    private static Language detectScriptLanguage(String text, Language fallback) {
        if (text == null) return fallback;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0900' && c <= '\u097F') return Language.HI;
            if (c >= '\u0B80' && c <= '\u0BFF') return Language.TA;
        }
        return fallback;
    }

    private static String politeSmallTalkFallback(String text, Language lang) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.matches(".*\\b(thank you|thanks|helpful|shukriya|dhanyavad|nandri)\\b.*")) {
            return lang.text(
                    "You're welcome! Let me know if you need anything else with your delivery.",
                    "आपका स्वागत है! अगर डिलीवरी से जुड़ी कोई और मदद चाहिए तो बताइए।",
                    "You're welcome! Agar delivery se judi koi aur help chahiye to batayein.",
                    "மிக்க மகிழ்ச்சி! உங்கள் டெலிவரி குறித்து வேறு ஏதேனும் உதவி வேண்டுமா?");
        }
        return null;
    }
}
