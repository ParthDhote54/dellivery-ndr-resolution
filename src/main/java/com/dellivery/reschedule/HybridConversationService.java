package com.dellivery.reschedule;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Layer B — Conversation orchestrator wrapping deterministic Layer C authority and optional Layer A LLM.
 * Strict invariants:
 * - Explicit session-scoped preferred language ALWAYS overrides input-language detection.
 * - Language preference switches NEVER increment clarification counters or trigger human escalation.
 * - Authoritative bookable dates are computed by SchedulingPolicy (Sunday excluded).
 * - Layer A NEVER executes mutations, NEVER overrides STOP/consent/recap/verification,
 *   and ALWAYS runs outside any SQL transaction.
 */
final class HybridConversationService {
    private static final Set<String> CONVERSATIONAL_STATUSES =
            Set.of("CONVERSATION", "CLARIFY", "REDIRECT", "HUMAN_OWNER", "POLICY_LIMIT");
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static final Pattern LANG_EN = Pattern.compile(
            "(?i)(?:\\b(?:please\\s+)?(?:speak|reply|respond|answer|talk|chat|write|switch|change|continue)\\s+(?:to\\s+|in\\s+|only\\s+in\\s+)?(?:eng(?:l+i?sh|lsih)|angrezi)\\b|\\b(?:eng(?:l+i?sh|lsih)|angrezi)\\s+(?:me|mein|m|please|pls|only|me\\s+reply|mein\\s+reply|mein\\s+baat|me\\s+baat|mein\\s+bolo|me\\s+bolo|mein\\s+samjhao|me\\s+samjhao)\\b|\\bmujhe\\b.*\\b(?:eng(?:l+i?sh|lsih)|angrezi)\\b|\\b(?:only|strictly)\\s+(?:eng(?:l+i?sh|lsih)|angrezi)\\b|\\b(?:eng(?:l+i?sh|lsih)|angrezi)\\s+(?:chahiye|chahite|chahie|do)\\b)");
    private static final Pattern LANG_HI = Pattern.compile(
            "(?i)(?:\\b(?:please\\s+)?(?:speak|reply|respond|answer|talk|chat|write|switch|change|continue)\\s+(?:to\\s+|in\\s+|only\\s+in\\s+)?hindi\\b|\\bhindi\\s+(?:me|mein|m|please|pls|only|mein\\s+baat|me\\s+baat|mein\\s+bolo|me\\s+bolo|mein\\s+samjhao|me\\s+samjhao)\\b|\\b(?:only|strictly)\\s+hindi\\b|\\bmujhe\\b.*\\bhindi\\b|\\bhindi\\s+(?:chahiye|chahite|chahie|do)\\b|हिंदी\\s*में|हिन्दी\\s*में)");
    private static final Pattern LANG_HINGLISH = Pattern.compile(
            "(?i)(?:\\b(?:please\\s+)?(?:speak|reply|respond|answer|talk|chat|write|switch|change|continue)\\s+(?:to\\s+|in\\s+|only\\s+in\\s+)?hinglish\\b|\\bhinglish\\s+(?:me|mein|m|please|pls|only|mein\\s+baat|me\\s+baat|mein\\s+bolo|me\\s+bolo|mein\\s+samjhao|me\\s+samjhao)\\b|\\b(?:only|strictly)\\s+hinglish\\b|\\bmujhe\\b.*\\bhinglish\\b|\\bhinglish\\s+(?:chahiye|chahite|chahie|do)\\b)");
    private static final Pattern LANG_TA = Pattern.compile(
            "(?i)(?:\\b(?:please\\s+)?(?:speak|reply|respond|answer|talk|chat|write|switch|change|continue)\\s+(?:to\\s+|in\\s+|only\\s+in\\s+)?tamil\\b|\\btamil\\s+(?:la|il|please|pls|only|reply|pesu|sollunga)\\b|\\b(?:only|strictly)\\s+tamil\\b|\\btamil\\s+(?:chahiye|chahite|vendum|venum)\\b|தமிழில்)");

    private final Reschedule workflow;
    private final CaseStore cases;
    private final ConversationalLlm llm;
    private final SessionConversationMemory memory = new SessionConversationMemory();
    private final Clock clock;
    private final SchedulingPolicy schedulingPolicy;
    private final ScopeRouter scopeRouter = new ScopeRouter();
    private final java.util.concurrent.atomic.AtomicLong localSocialTurns = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong localUnrelatedTurns = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong localLangSwitchTurns = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong llmTurns = new java.util.concurrent.atomic.AtomicLong();

    HybridConversationService(Reschedule workflow, CaseStore cases, ConversationalLlm llm, Clock clock) {
        this.workflow = workflow;
        this.cases = cases;
        this.llm = llm == null ? ConversationalLlm.DISABLED : llm;
        this.clock = clock;
        this.schedulingPolicy = new SchedulingPolicy(clock);
    }

    boolean llmActive() { return llm.active(); }
    String providerName() { return llm.providerName(); }
    String modelName() { return llm.modelName(); }
    java.util.Map<String, Object> telemetry() {
        long local = localSocialTurns.get() + localUnrelatedTurns.get() + localLangSwitchTurns.get();
        long external = llmTurns.get();
        long total = local + external;
        return java.util.Map.of(
                "localSocialTurns", localSocialTurns.get(),
                "localUnrelatedTurns", localUnrelatedTurns.get(),
                "localLangSwitchTurns", localLangSwitchTurns.get(),
                "llmTurns", external,
                "localSharePct", total == 0 ? 0.0 : Math.round((local * 1000.0) / total) / 10.0,
                "llmCalls", llm.totalCallsMade(),
                "promptTokens", llm.totalPromptTokens(),
                "outputTokens", llm.totalOutputTokens()
        );
    }

    Reschedule.Reply handleCustomerTurn(UUID caseId, UUID commandId, String rawText, String sessionScope) {
        // 0. Handle explicit natural-language language preference switches FIRST
        // so they NEVER increment clarification counters or trigger HUMAN_OWNER escalation.
        if (rawText != null && !Language.withdrawal(rawText)) {
            String trimmed = rawText.strip();
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("language ")) {
                Language selected = parseLangCommand(lower.substring("language ".length()).strip());
                if (selected != null) {
                    memory.setPreferredLanguage(sessionScope, selected);
                    Reschedule.Reply synced = workflow.customerTurn(caseId, commandId, trimmed, sessionScope);
                    if (synced == null) {
                        memory.clear(sessionScope);
                        return null;
                    }
                    return new Reschedule.Reply(synced.status(), synced.revision(), languageAck(selected));
                }
            }
            Language naturalSwitch = detectExplicitLanguageRequest(trimmed);
            if (naturalSwitch != null) {
                memory.setPreferredLanguage(sessionScope, naturalSwitch);
                localLangSwitchTurns.incrementAndGet();
                // Best-effort sync of Layer C language column using clean "language <code>" command
                // (never sends the raw prose into Layer C clarification/escalation!).
                Reschedule.Reply synced = workflow.customerTurn(caseId, commandId, "language " + naturalSwitch.name().toLowerCase(Locale.ROOT), sessionScope);
                if (synced == null) {
                    memory.clear(sessionScope);
                    return null;
                }
                String ack = languageAck(naturalSwitch);
                memory.append(sessionScope, trimmed, ack);
                return new Reschedule.Reply("CONVERSATION", synced.revision(), ack);
            }

            // 0b. Cost-aware scope routing for pure Category A (social/emotional) and Category C (unrelated/weather).
            // Bypasses Layer C clarification counters, preserves pending confirmations, and spends ZERO LLM tokens.
            Language preLang = memory.preferredLanguage(sessionScope);
            if (preLang == null) {
                try {
                    var r = cases.find(caseId);
                    preLang = r.language() == Language.UNKNOWN ? Language.EN : r.language();
                } catch (RuntimeException ignored) {
                    preLang = Language.EN;
                }
            }
            ScopeRouter.Decision scope = scopeRouter.route(
                    trimmed,
                    preLang,
                    memory.hasUsedJoke(sessionScope),
                    () -> memory.tryConsumeJoke(sessionScope));
            if (scope.category() != ScopeRouter.Category.BUSINESS && scope.localReply() != null) {
                // Verify session is active and not suppressed without incrementing clarification counters.
                try {
                    var r = cases.find(caseId);
                    if (r.suppressed() || !cases.sessionActive(r, sessionScope)) {
                        memory.clear(sessionScope);
                        return null;
                    }
                    if (scope.category() == ScopeRouter.Category.SOCIAL) localSocialTurns.incrementAndGet();
                    else localUnrelatedTurns.incrementAndGet();
                    memory.append(sessionScope, trimmed, scope.localReply());
                    return new Reschedule.Reply("CONVERSATION", r.revision(), scope.localReply());
                } catch (RuntimeException ignored) {
                    // Fall through to authoritative Layer C check if session lookup fails.
                }
            }
        }

        // 1. Always execute Layer C deterministic authority first (STOP, scope, consent, idempotency, effects).
        Reschedule.Reply deterministic = workflow.customerTurn(caseId, commandId, rawText, sessionScope);
        if (deterministic == null) {
            memory.clear(sessionScope);
            return null;
        }

        // Resolve the SINGLE authoritative session output language.
        Language preferred = memory.preferredLanguage(sessionScope);
        Language effectiveOutputLang = preferred;
        if (effectiveOutputLang == null) {
            try {
                var r = cases.find(caseId);
                effectiveOutputLang = r.language() == Language.UNKNOWN ? Language.EN : r.language();
            } catch (RuntimeException ignored) {
                effectiveOutputLang = Language.EN;
            }
        }

        // 2. Skip Layer A if disabled, raw confirm command, or if Layer C produced an authoritative state transition.
        if (!llm.active() || rawText == null || !CONVERSATIONAL_STATUSES.contains(deterministic.status())) {
            return deterministic;
        }
        String lower = rawText.strip().toLowerCase(Locale.ROOT);
        if (lower.startsWith("confirm ")) {
            return deterministic;
        }

        // 3. Enforce strict pre-egress privacy boundary (never send PII, addresses, AWBs, tokens, or STOP).
        var sanitized = PrivacyRedactor.sanitizeForSyntheticDemo(rawText, false);
        if (sanitized.isEmpty()) {
            return localizedFallback(deterministic, effectiveOutputLang, rawText);
        }

        // 4. Snapshot read-only authoritative context outside any write transaction.
        ConversationalLlm.TurnContext ctx;
        try {
            var row = cases.find(caseId);
            var latest = cases.latest(caseId);
            var currentChoice = cases.choice(row);
            // ONLY auto-detect script when the user has NOT set an explicit session preference.
            Language targetLang = preferred != null
                    ? preferred
                    : detectScriptLanguage(sanitized.get(), row.language() == Language.UNKNOWN ? Language.EN : row.language());
            effectiveOutputLang = targetLang;
            String pendingSummary = (currentChoice != null && (latest == null || latest.revision() < row.revision()))
                    ? currentChoice.value().kind().name() + " (awaiting explicit confirmation, Rev " + row.revision() + ")"
                    : null;
            String verifiedSummary = (latest != null && "VERIFIED".equals(latest.state()))
                    ? latest.kind().name() + " recorded (Rev " + latest.revision() + "; live delivery/payment receipt NOT verified)"
                    : null;
            boolean canReattempt = !"CUSTOMER_REFUSED".equals(row.reason())
                    && !(latest != null && "VERIFIED".equals(latest.state()) && latest.kind() == ActionChoice.Kind.REATTEMPT);
            ctx = new ConversationalLlm.TurnContext(
                    targetLang,
                    row.reason(),
                    row.epoch() > 0 ? "HUMAN" : "AUTOMATION",
                    pendingSummary,
                    verifiedSummary,
                    canReattempt,
                    cases.proposedDay(row, sessionScope),
                    LocalDate.now(clock.withZone(IST)),
                    computeValidDates(),
                    memory.history(sessionScope),
                    sanitized.get()
            );
        } catch (RuntimeException unavailable) {
            return localizedFallback(deterministic, effectiveOutputLang, sanitized.get());
        }

        // 5. Invoke Layer A completely outside SQL transactions; fall back gracefully in the EXACT target language.
        llmTurns.incrementAndGet();
        var llmResult = llm.respond(ctx);
        if (!llmResult.ok() || llmResult.reply() == null || llmResult.reply().isBlank()) {
            return localizedFallback(deterministic, effectiveOutputLang, sanitized.get());
        }
        memory.append(sessionScope, sanitized.get(), llmResult.reply());
        return new Reschedule.Reply(deterministic.status(), deterministic.revision(), llmResult.reply());
    }

    void clearSession(String sessionScope) {
        memory.clear(sessionScope);
    }

    List<String> computeValidDates() {
        LocalDate today = LocalDate.now(clock.withZone(IST));
        var list = new ArrayList<String>();
        for (int i = 1; i <= 4; i++) {
            LocalDate d = today.plusDays(i);
            if (schedulingPolicy.allowedDate(d)) {
                String dayName = d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
                list.add(d + " (" + dayName + ")");
            }
        }
        return list;
    }

    static Language detectExplicitLanguageRequest(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 200) return null;
        String s = raw.strip();
        if (LANG_HINGLISH.matcher(s).find()) return Language.HINGLISH;
        if (LANG_EN.matcher(s).find()) return Language.EN;
        if (LANG_HI.matcher(s).find()) return Language.HI;
        if (LANG_TA.matcher(s).find()) return Language.TA;
        return null;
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

    static Language detectScriptLanguage(String text, Language fallback) {
        if (text == null) return fallback;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0900' && c <= '\u097F') return Language.HI;
            if (c >= '\u0B80' && c <= '\u0BFF') return Language.TA;
        }
        return fallback;
    }

    static String languageAck(Language lang) {
        return lang.text(
                "Sure, I will reply in English from now on. How can I help you?",
                "जी बिल्कुल, अब से मैं हिन्दी में जवाब दूँगा। मैं आपकी क्या मदद कर सकता हूँ?",
                "Bilkul, ab se main Hinglish mein reply karunga. Main aapki kya help kar sakta hoon?",
                "நிச்சயமாக, இனிமேல் நான் தமிழில் பதிலளிப்பேன். நான் உங்களுக்கு எப்படி உதவலாம்?");
    }

    private static Reschedule.Reply localizedFallback(Reschedule.Reply deterministic, Language lang, String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\b(thank you|thanks|helpful|shukriya|dhanyavad|nandri)\\b.*")) {
            return new Reschedule.Reply(deterministic.status(), deterministic.revision(), lang.text(
                    "You're welcome! Let me know if you need anything else with your delivery.",
                    "आपका स्वागत है! अगर डिलीवरी से जुड़ी कोई और मदद चाहिए तो बताइए।",
                    "You're welcome! Agar delivery se judi koi aur help chahiye to batayein.",
                    "மிக்க மகிழ்ச்சி! உங்கள் டெலிவரி குறித்து வேறு ஏதேனும் உதவி வேண்டுமா?"));
        }
        if ("HUMAN_OWNER".equals(deterministic.status())) {
            return new Reschedule.Reply(deterministic.status(), deterministic.revision(), lang.text(
                    "I am temporarily unable to generate a live reply, and your case is with our support team for review. No delivery action has been booked automatically.",
                    "फिलहाल मैं तुरंत उत्तर नहीं दे पा रहा हूँ और आपका मामला हमारी सहायता टीम के पास समीक्षा के लिए है। कोई भी डिलीवरी बदलाव अपने-आप दर्ज नहीं किया गया है।",
                    "Abhi live reply generate nahi ho paa raha hai, aur aapka case hamari support team ke paas review ke liye hai. Koi delivery change apne aap book nahi hua hai.",
                    "தற்போது நேரடி பதில் அளிக்க முடியவில்லை, மேலும் உங்கள் வழக்கு எங்கள் உதவி குழுவின் பரிசீலனையில் உள்ளது. எந்த டெலிவரி மாற்றமும் தானாகப் பதிவு செய்யப்படவில்லை."));
        }
        return deterministic;
    }
}
