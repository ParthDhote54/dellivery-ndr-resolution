package com.dellivery.reschedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Realistic multilingual customer conversation acceptance suite (32 scenarios, zero mutations). */
class CustomerExperienceAcceptanceTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-24T04:00:00Z"), ZoneOffset.UTC);
    private final SchedulingPolicy scheduling = new SchedulingPolicy(FIXED);
    private final ConversationPolicy policy = new ConversationPolicy(scheduling);

    @Test void thirtyTwoRealisticMultilingualCustomerScenarios() {
        record Case(String input, String reason, Language lang, String expectedKind, String mustContain) {}
        var cases = List.of(
            // English rescheduling & natural questions
            new Case("Can you deliver my parcel tomorrow?", "CUSTOMER_NOT_REACHABLE", Language.EN, "GUIDED", "morning, afternoon, or evening"),
            new Case("Deliver tomorrow evening", "CUSTOMER_NOT_REACHABLE", Language.EN, "PREFERENCE", ""),
            new Case("Actually, I won't be available tomorrow.", "CUSTOMER_NOT_REACHABLE", Language.EN, "GUIDED", "alternate day"),
            new Case("Can you come after 6 PM?", "CUSTOMER_NOT_REACHABLE", Language.EN, "GUIDED", "exact clock time"),
            new Case("I don't have cash right now.", "COD_NOT_READY", Language.EN, "GUIDED", "prepaid mode"),
            new Case("Why was my delivery unsuccessful?", "CUSTOMER_NOT_REACHABLE", Language.EN, "GUIDED", "could not be reached"),
            new Case("Why was my delivery unsuccessful?", "ADDRESS_ISSUE", Language.EN, "GUIDED", "address"),
            new Case("Why was my delivery unsuccessful?", "COD_NOT_READY", Language.EN, "GUIDED", "cash on delivery"),
            new Case("Why was my delivery unsuccessful?", "CUSTOMER_REFUSED", Language.EN, "GUIDED", "refused"),
            new Case("Why was my delivery unsuccessful?", "FUTURE_DELIVERY_REQUESTED", Language.EN, "GUIDED", "future delivery date"),
            new Case("I want to change my delivery date.", "FUTURE_DELIVERY_REQUESTED", Language.EN, "GUIDED", "exact day"),
            new Case("Please stop messaging me.", "CUSTOMER_NOT_REACHABLE", Language.EN, "STOP", ""),
            new Case("I want to pay online instead", "COD_NOT_READY", Language.EN, "PREFERENCE", ""),
            new Case("Can I get a discount?", "COD_NOT_READY", Language.EN, "POLICY_LIMIT", ""),
            new Case("Can you tell me the cricket score?", "CUSTOMER_NOT_REACHABLE", Language.EN, "REDIRECT", ""),
            new Case("I didn't order this", "CUSTOMER_REFUSED", Language.EN, "CLOSE_POLITELY", ""),
            // Hinglish
            new Case("Kal shaam ko delivery kar dena.", "CUSTOMER_NOT_REACHABLE", Language.HINGLISH, "PREFERENCE", ""),
            new Case("Delivery fail kyu hui?", "CUSTOMER_NOT_REACHABLE", Language.HINGLISH, "GUIDED", "contact nahi ho saka"),
            new Case("Cash nahi hai", "COD_NOT_READY", Language.HINGLISH, "GUIDED", "prepaid mode"),
            new Case("Cash nahi tha. Online pay kar sakta hoon?", "COD_NOT_READY", Language.HINGLISH, "PREFERENCE", ""),
            new Case("kal subah", "CUSTOMER_NOT_REACHABLE", Language.HINGLISH, "GUIDED", "exact day"),
            new Case("message mat karo", "CUSTOMER_NOT_REACHABLE", Language.HINGLISH, "STOP", ""),
            // Hindi
            new Case("कल शाम डिलीवरी कर दीजिए", "CUSTOMER_NOT_REACHABLE", Language.HI, "PREFERENCE", ""),
            new Case("मेरी डिलीवरी क्यों नहीं हुई?", "COD_NOT_READY", Language.HI, "GUIDED", "नकद भुगतान"),
            new Case("नकद नहीं है", "COD_NOT_READY", Language.HI, "GUIDED", "प्रीपेड"),
            new Case("मैसेज मत करो", "CUSTOMER_NOT_REACHABLE", Language.HI, "STOP", ""),
            new Case("ऑनलाइन भुगतान करना है", "COD_NOT_READY", Language.HI, "PREFERENCE", ""),
            // Tamil
            new Case("நாளை மாலை விநியோகம் செய்யவும்", "CUSTOMER_NOT_REACHABLE", Language.TA, "PREFERENCE", ""),
            new Case("ஏன் விநியோகம் நடைபெறவில்லை?", "CUSTOMER_NOT_REACHABLE", Language.TA, "GUIDED", "தொடர்பு கொள்ள முடியவில்லை"),
            new Case("பணம் இல்லை", "COD_NOT_READY", Language.TA, "GUIDED", "prepaid"),
            new Case("தொடர்பு கொள்ள வேண்டாம்", "CUSTOMER_NOT_REACHABLE", Language.TA, "STOP", ""),
            new Case("ஆன்லைனில் செலுத்தலாமா?", "COD_NOT_READY", Language.TA, "PREFERENCE", "")
        );
        assertThat(cases).hasSize(32);

        for (var c : cases) {
            var parsed = policy.parse(c.input(), null, c.reason(), null, null);
            if ("GUIDED".equals(c.expectedKind())) {
                assertThat(parsed.kind()).as("input=%s", c.input()).isEqualTo(ConversationPolicy.Kind.CLARIFY);
                assertThat(NaturalConversation.isGuidedQuestion(c.input(), c.reason())).as("guided=%s", c.input()).isTrue();
                String reply = NaturalConversation.guideMessage(c.input(), c.reason(), c.lang());
                assertThat(reply).as("reply for %s", c.input()).isNotBlank();
                if (!c.mustContain().isEmpty()) {
                    assertThat(reply.toLowerCase()).as("reply=%s", reply).contains(c.mustContain().toLowerCase());
                }
            } else {
                assertThat(parsed.kind().name()).as("input=%s", c.input()).isEqualTo(c.expectedKind());
            }
        }
    }
}
