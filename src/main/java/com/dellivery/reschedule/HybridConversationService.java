package com.dellivery.reschedule;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Participant chat always stays local. Only the deterministic workflow may authorize a reply or effect. */
final class HybridConversationService {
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
    private final Clock clock;
    private final SchedulingPolicy schedulingPolicy;
    HybridConversationService(Reschedule workflow, Clock clock) {
        this.workflow = workflow;
        this.clock = clock;
        this.schedulingPolicy = new SchedulingPolicy(clock);
    }

    boolean llmActive() { return false; }
    String providerName() { return "disabled"; }
    String modelName() { return "none"; }
    java.util.Map<String, Object> telemetry() {
        return java.util.Map.of("llmCalls", 0, "promptTokens", 0, "outputTokens", 0);
    }

    Reschedule.Reply handleCustomerTurn(UUID caseId, UUID commandId, String rawText, String sessionScope) {
        // The workflow checks current contact, ownership, brand policy and session scope
        // before it handles a language choice or a local conversational turn.
        Language requested = Language.withdrawal(rawText) ? null : detectExplicitLanguageRequest(rawText);
        if (requested != null && !ScopeRouter.hasMaterialAction(rawText.replaceFirst(
                "(?iu)^\\s*(?:please\\s+)?change\\s+(?:to|language to)\\s+", ""))) {
            rawText = "language " + requested.name().toLowerCase(Locale.ROOT);
        }

        return workflow.customerTurn(caseId, commandId, rawText, sessionScope);
    }

    void clearSession(String sessionScope) {
        workflow.clearCustomerSession(sessionScope);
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

    static String languageAck(Language lang) {
        return lang.text(
                "Sure, I will reply in English from now on. How can I help you?",
                "जी बिल्कुल, अब से मैं हिन्दी में जवाब दूँगा। मैं आपकी क्या मदद कर सकता हूँ?",
                "Bilkul, ab se main Hinglish mein reply karunga. Main aapki kya help kar sakta hoon?",
                "நிச்சயமாக, இனிமேல் நான் தமிழில் பதிலளிப்பேன். நான் உங்களுக்கு எப்படி உதவலாம்?");
    }

}
