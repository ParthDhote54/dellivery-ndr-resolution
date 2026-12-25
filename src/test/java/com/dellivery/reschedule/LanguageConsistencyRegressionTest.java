package com.dellivery.reschedule;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 40+ explicit language preference, Sunday exclusion, and outbound prompt consistency checks.
 */
class LanguageConsistencyRegressionTest {
    @Test void detectsNaturalLanguageSwitchInstructionsIncludingTypos() {
        List<String> englishRequests = List.of(
                "mujhe na english me reply chahite",
                "mujhe english mein reply chahiye",
                "Please speak in English.",
                "English mein baat karo",
                "english please",
                "From now on, answer only in English.",
                "reply in english",
                "switch to english",
                "talk in english",
                "only english",
                "english me bolo",
                "english me samjhao",
                "englsih please",
                "angrezi mein baat karo"
        );
        for (String q : englishRequests) {
            assertThat(HybridConversationService.detectExplicitLanguageRequest(q))
                    .as("Expected EN for: %s", q)
                    .isEqualTo(Language.EN);
        }

        List<String> hindiRequests = List.of(
                "Hindi mein samjhao",
                "hindi me baat karo",
                "please reply in hindi",
                "mujhe hindi chahiye",
                "hindi please",
                "hindi me bolo",
                "हिंदी में जवाब दो",
                "हिन्दी में बताइए",
                "switch to hindi",
                "only hindi"
        );
        for (String q : hindiRequests) {
            assertThat(HybridConversationService.detectExplicitLanguageRequest(q))
                    .as("Expected HI for: %s", q)
                    .isEqualTo(Language.HI);
        }

        List<String> hinglishRequests = List.of(
                "Hinglish mein bolo",
                "hinglish me reply karo",
                "please speak in hinglish",
                "hinglish please",
                "switch to hinglish",
                "mujhe hinglish chahiye",
                "hinglish me samjhao",
                "hinglish mein baat karo"
        );
        for (String q : hinglishRequests) {
            assertThat(HybridConversationService.detectExplicitLanguageRequest(q))
                    .as("Expected HINGLISH for: %s", q)
                    .isEqualTo(Language.HINGLISH);
        }

        List<String> tamilRequests = List.of(
                "Tamil please",
                "please reply in tamil",
                "tamil la pesu",
                "tamil il sollunga",
                "தமிழில் பதிலளிக்கவும்",
                "switch to tamil",
                "tamil venum",
                "tamil vendum"
        );
        for (String q : tamilRequests) {
            assertThat(HybridConversationService.detectExplicitLanguageRequest(q))
                    .as("Expected TA for: %s", q)
                    .isEqualTo(Language.TA);
        }

        // Ordinary sentences must NOT trigger accidental language switch
        for (String normal : List.of("aap kaise ho", "mera order kaha hai", "kal evening ko deliver karo", "yes", "What does COD mean?", "How are you?")) {
            assertThat(HybridConversationService.detectExplicitLanguageRequest(normal))
                    .as("Expected null (no switch) for: %s", normal)
                    .isNull();
        }
    }

    @Test void outboundPromptEnforcesExplicitLanguageAndExcludesSunday() {
        // Friday 2026-12-25 IST => valid dates MUST include 2026-12-26 (Saturday) & 2026-12-28 (Monday) and EXCLUDE 2026-12-27 (Sunday)
        var service = new HybridConversationService(null, null, ConversationalLlm.DISABLED,
                Clock.fixed(Instant.parse("2026-12-25T10:00:00Z"), ZoneOffset.UTC));
        var validDates = service.computeValidDates();
        assertThat(validDates).containsExactly("2026-12-26 (Saturday)", "2026-12-28 (Monday)");
        assertThat(String.join(",", validDates)).doesNotContain("2026-12-27").doesNotContain("Sunday");

        String json = GeminiConversationalLlm.buildOutboundPayloadJson(new ConversationalLlm.TurnContext(
                Language.EN, "CUSTOMER_NOT_REACHABLE", "AUTOMATION", null, null,
                true, null, LocalDate.of(2026, 12, 25), validDates,
                List.of(), "aap kaise ho"));
        assertThat(json)
                .contains("MANDATORY OUTPUT LANGUAGE: You MUST respond STRICTLY in English")
                .contains("2026-12-26 (Saturday)")
                .contains("2026-12-28 (Monday)")
                .doesNotContain("2026-12-27");
    }

    @Test void languageAckMatchesExactSelectedLanguageAndScript() {
        assertThat(HybridConversationService.languageAck(Language.EN)).contains("English");
        assertThat(HybridConversationService.languageAck(Language.HI)).contains("हिन्दी");
        assertThat(HybridConversationService.languageAck(Language.HINGLISH)).contains("Hinglish");
        assertThat(HybridConversationService.languageAck(Language.TA)).contains("தமிழில்");
    }
}
