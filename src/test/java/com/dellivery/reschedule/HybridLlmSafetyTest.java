package com.dellivery.reschedule;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HybridLlmSafetyTest {
    @Test void privacyRedactorStripsIdentifiersAndBlocksSecretsAndStop() {
        // Redacts identifying tokens safely
        var cleaned = PrivacyRedactor.sanitizeForSyntheticDemo(
                "Call 9876543210 or mail test@example.com for SYN-42 pin 462001 id 123e4567-e89b-12d3-a456-426614174000",
                false);
        assertThat(cleaned).isPresent();
        assertThat(cleaned.get())
                .doesNotContain("9876543210", "test@example.com", "SYN-42", "462001", "123e4567-e89b-12d3-a456-426614174000")
                .contains("[phone]", "[email]", "[shipment]", "[pin]", "[id]");

        // Hard-blocks STOP, protected turns, addresses, API keys, and 43-char session tokens
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Please stop messaging me.", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("address 12 Main St | Park | Bhopal | 462001", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("House no 42, Gandhi Nagar", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Kal ghar pe nahi rahunga.", false)).contains("Kal ghar pe nahi rahunga.");
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Hello", true)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("key is AIzaSyABCDEF1234567890abcdef12345", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("token AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", false)).isEmpty();
    }

    @Test void sessionMemoryIsolatesSessionsAndClearsOnRevoke() {
        var mem = new SessionConversationMemory();
        mem.append("scope-a", "What is COD?", "Cash on delivery.");
        mem.append("scope-b", "Hi", "Hello!");
        assertThat(mem.history("scope-a")).hasSize(2);
        assertThat(mem.history("scope-b")).hasSize(2);
        assertThat(mem.history("scope-a").getFirst().text()).isEqualTo("What is COD?");

        mem.clear("scope-a");
        assertThat(mem.history("scope-a")).isEmpty();
        assertThat(mem.history("scope-b")).hasSize(2);

        // Sliding window cap
        for (int i = 0; i < 10; i++) {
            mem.append("scope-c", "q" + i, "a" + i);
        }
        assertThat(mem.history("scope-c")).hasSize(12);
    }

    @Test void geminiLayerAFailsClosedAndProtectsCredentials() {
        assertThatThrownBy(() -> new GeminiConversationalLlm.Settings(
                true, "", "gemini-3.1-flash-lite", null, 100, 1000, 8))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiConversationalLlm.Settings(
                true, "synthetic-key", "invalid-model", null, 100, 1000, 8))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GeminiConversationalLlm.Settings(
                true, "synthetic-key", "gemini-3.1-flash-lite", null, 9999, 1000, 8))
                .isInstanceOf(IllegalArgumentException.class);

        var settings = new GeminiConversationalLlm.Settings(false, null, "gemini-3.1-flash-lite", null, 100, 0, 5);
        assertThat(settings.toString()).doesNotContain("synthetic-key");

        try (var llm = new GeminiConversationalLlm(settings)) {
            assertThat(llm.active()).isFalse();
            var res = llm.respond(new ConversationalLlm.TurnContext(
                    Language.EN, "CUSTOMER_NOT_REACHABLE", "AUTOMATION", null, null,
                    true, null, LocalDate.of(2026, 12, 25),
                    List.of("2026-12-26 (Saturday)", "2026-12-28 (Monday)"),
                    List.of(), "What is AI?"));
            assertThat(res.ok()).isFalse();
            assertThat(res.failureReason()).isEqualTo("DISABLED_OR_EMPTY");
            assertThat(llm.totalCalls()).isZero();
        }
    }

    @Test void weekdayCorrectorFixesHallucinatedFridayForSaturdayDec26() {
        String fixed = GeminiConversationalLlm.correctHallucinatedWeekdays(
                "I can offer you delivery on Friday, December 26, or Sunday, December 28.",
                LocalDate.of(2026, 12, 25));
        assertThat(fixed)
                .contains("Saturday, December 26")
                .contains("Monday, December 28")
                .doesNotContain("Friday, December 26")
                .doesNotContain("Sunday, December 28");
    }
}
