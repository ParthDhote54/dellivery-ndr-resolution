package com.dellivery.reschedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConversationPolicyTest {
    final ConversationPolicy policy=new ConversationPolicy(new SchedulingPolicy(Clock.fixed(Instant.parse("2026-12-22T01:00:00Z"),ZoneOffset.UTC)));

    @Test void nativeLanguagesAndAmbiguousConfirmation() {
        for(String text:new String[]{"tomorrow evening","2026-12-23 शाम","2026-12-23 shaam","2026-12-23 மாலை"}){
            var choice=policy.parse(text,null).choice();
            assertThat(choice.schedule().slot()).isEqualTo(SchedulingPolicy.Slot.EVENING);
            assertThat(policy.valid(choice,"CUSTOMER_NOT_REACHABLE")).isTrue();
        }
        assertThat(policy.parse("कल सुबह",null).kind()).isEqualTo(ConversationPolicy.Kind.CLARIFY);
        assertThat(policy.parse("confirm 1 2026-12-23 नहीं शाम",null).kind()).isEqualTo(ConversationPolicy.Kind.CLARIFY);
        assertThat(policy.parse("தொடர்பு கொள்ள வேண்டாம்",null).kind()).isEqualTo(ConversationPolicy.Kind.STOP);
        assertThat(policy.parse("please stop delaying my parcel",null).kind()).isEqualTo(ConversationPolicy.Kind.CLARIFY);
        assertThat(Language.HI.opening("COD_NOT_READY")).contains("भुगतान");
        assertThat(Language.TA.recap(policy.parse("2026-12-23 மாலை",null).choice(),2,false)).contains("மாலை","2026-12-23");
    }

    @Test void protectedProjectionRejectsIdentifyingAndUnsupportedContent() {
        var allowed=CandidateReader.project("நாளை மாலை",Language.TA,false).orElseThrow();
        assertThat(allowed.day()).isEqualTo(CandidateReader.Day.TOMORROW);
        assertThat(allowed.window()).isEqualTo(CandidateReader.Window.EVENING);
        assertThat(CandidateReader.project("tomorrow evening PRIVATE_SENTINEL",Language.EN,false)).isEmpty();
        assertThat(CandidateReader.project("tomorrow evening",Language.EN,true)).isEmpty();
        assertThat(CandidateReader.project("stop",Language.EN,false)).isEmpty();
        assertThat(CandidateReader.validate(allowed,"{\"day\":\"TOMORROW\",\"window\":\"EVENING\",\"clarify\":false}")).isNotNull();
        assertThat(CandidateReader.validate(allowed,"{\"day\":\"TODAY\",\"window\":\"EVENING\",\"clarify\":false}")).isNull();
        assertThat(CandidateReader.validate(allowed,"{\"day\":\"TOMORROW\",\"window\":\"EVENING\",\"clarify\":false,\"action\":\"send\"}")).isNull();
        assertThat(CandidateReader.validate(allowed,null)).isNull();
    }

    @Test void providerDefaultAndCryptoScope() {
        assertThatThrownBy(()->new GeminiCandidateReader.Settings(true,false,"gemini-candidate","synthetic",1))
                .isInstanceOf(IllegalArgumentException.class);
        try(var reader=new GeminiCandidateReader(new GeminiCandidateReader.Settings(false,false,null,null,0))){
            assertThat(reader.read(new CandidateReader.Projection(Language.EN,CandidateReader.Day.TOMORROW,
                    CandidateReader.Window.EVENING,false)).outcome()).isEqualTo("DISABLED_OR_BUDGET");
        }
        byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        var box=new ProtectedData(java.util.Base64.getEncoder().encodeToString(key));
        String value="SYNTHETIC_ADDRESS_SENTINEL";
        String sealed=box.encrypt(value,"case-one");
        assertThat(sealed).doesNotContain(value);
        assertThat(box.decrypt(sealed,"case-one")).isEqualTo(value);
        assertThatThrownBy(()->box.decrypt(sealed,"other-case")).isInstanceOf(IllegalStateException.class);
        assertThat(box.digest(value)).isNotEqualTo(EvidenceDigest.sha256(value));
    }
}
