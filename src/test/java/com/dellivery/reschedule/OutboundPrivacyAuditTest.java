package com.dellivery.reschedule;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Priority 0 outbound privacy payload audit using strictly invented sentinel data.
 * Verifies no phone numbers, emails, PINs, AWBs, UUIDs, addresses, API keys, bearer tokens,
 * opaque session tokens, or STOP messages can appear in an outbound Gemini Layer A request body.
 */
class OutboundPrivacyAuditTest {
    @Test void outboundPayloadExcludesAllRestrictedSentinels() {
        String sentinelPhone = "9876501234";
        String sentinelEmail = "sentinel.user@example.invalid";
        String sentinelPin = "462001";
        String sentinelAwb = "SYN-998877";
        String sentinelUuid = UUID.fromString("11111111-2222-3333-4444-555555555555").toString();
        String sentinelApiKey = "AIzaSySENTINELKEY0123456789abcdef1234";
        String sentinelBearer = "Bearer sentinel.jwt.token.value.999";
        String sentinelOpaque = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";

        // 1. Identifying fields in ordinary message are stripped before payload construction
        var sanitized = PrivacyRedactor.sanitizeForSyntheticDemo(
                "My order " + sentinelAwb + " (" + sentinelUuid + ") pin " + sentinelPin
                        + " phone " + sentinelPhone + " mail " + sentinelEmail + " needs help.",
                false);
        assertThat(sanitized).isPresent();
        String json = GeminiConversationalLlm.buildOutboundPayloadJson(new ConversationalLlm.TurnContext(
                Language.EN, "CUSTOMER_NOT_REACHABLE", "AUTOMATION",
                null, null, true, null, LocalDate.of(2026, 12, 25),
                List.of("2026-12-26 (Saturday)", "2026-12-28 (Monday)"),
                List.of(
                        new ConversationalLlm.Message("customer", "Hi"),
                        new ConversationalLlm.Message("customer", "Call " + sentinelPhone + " about " + sentinelAwb),
                        new ConversationalLlm.Message("customer", sentinelBearer)
                ),
                sanitized.get()));

        assertThat(json)
                .doesNotContain(sentinelPhone, sentinelEmail, sentinelPin, sentinelAwb, sentinelUuid)
                .doesNotContain(sentinelApiKey, sentinelBearer, sentinelOpaque)
                .doesNotContain("x-goog-api-key", "Authorization", "DELLIVERY_HOSTED");

        // 2. Hard-blocked turns produce empty Optional => ZERO outbound HTTP call
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("STOP", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Please stop messaging me", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("address 99 Demo Rd | Landmark | City | 462001", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Flat 12B, Horizon Heights, Bhopal", false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Here is my key " + sentinelApiKey, false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo(sentinelBearer, false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("tok " + sentinelOpaque, false)).isEmpty();
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("protected", true)).isEmpty();

        // 3. Allowed natural Hinglish / English / Hindi / Tamil sentences remain intact
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("Kal ghar pe nahi rahunga.", false))
                .contains("Kal ghar pe nahi rahunga.");
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("मेरी डिलीवरी छूट गई", false))
                .contains("मेरी डिलीवरी छूट गई");
        assertThat(PrivacyRedactor.sanitizeForSyntheticDemo("என் பார்சல் எங்கே?", false))
                .contains("என் பார்சல் எங்கே?");
    }
}
