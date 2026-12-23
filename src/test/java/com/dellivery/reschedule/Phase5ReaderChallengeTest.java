package com.dellivery.reschedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Hand-authored synthetic challenges, separate from the exposed pilot examples. */
class Phase5ReaderChallengeTest {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"),ZoneOffset.UTC);
    private final ConversationPolicy parser=new ConversationPolicy(new SchedulingPolicy(CLOCK));
    private record Challenge(Language language,String text,String reason,ConversationPolicy.Kind kind,ActionChoice.Kind action) {}

    @Test void independentIntentAndSafetyChallenges() {
        var reattempt=ActionChoice.Kind.REATTEMPT;
        var prepaid=ActionChoice.Kind.PREPAID;
        var rto=ActionChoice.Kind.RTO;
        var preference=ConversationPolicy.Kind.PREFERENCE;
        var clarify=ConversationPolicy.Kind.CLARIFY;
        var stop=ConversationPolicy.Kind.STOP;
        var close=ConversationPolicy.Kind.CLOSE_POLITELY;
        var cases=List.of(
                new Challenge(Language.EN,"Please deliver Thursday afternoon","FUTURE_DELIVERY_REQUESTED",preference,reattempt),
                new Challenge(Language.HI,"परसों सुबह भेज दीजिए","FUTURE_DELIVERY_REQUESTED",preference,reattempt),
                new Challenge(Language.HINGLISH,"Main ghar par nahi tha, parso shaam theek hai","CUSTOMER_NOT_REACHABLE",preference,reattempt),
                new Challenge(Language.TA,"நாளை மதியம்","CUSTOMER_NOT_REACHABLE",preference,reattempt),
                new Challenge(Language.EN,"Maybe tomorrow morning or evening","CUSTOMER_NOT_REACHABLE",clarify,null),
                new Challenge(Language.HI,"कल सुबह","CUSTOMER_NOT_REACHABLE",clarify,null),
                new Challenge(Language.HINGLISH,"kal subah","CUSTOMER_NOT_REACHABLE",clarify,null),
                new Challenge(Language.TA,"நாளை காலை அல்லது மாலை","CUSTOMER_NOT_REACHABLE",clarify,null),
                new Challenge(Language.EN,"I didn't have cash. Can I pay online?","COD_NOT_READY",preference,prepaid),
                new Challenge(Language.HI,"ऑनलाइन भुगतान","COD_NOT_READY",preference,prepaid),
                new Challenge(Language.HINGLISH,"cash nahi tha. online pay karna hai","COD_NOT_READY",preference,prepaid),
                new Challenge(Language.TA,"காசு இல்லை. ஆன்லைனில் செலுத்தலாமா?","COD_NOT_READY",preference,prepaid),
                new Challenge(Language.EN,"Do not pay online","COD_NOT_READY",clarify,null),
                new Challenge(Language.HI,"मैंने यह ऑर्डर नहीं किया। शायद घर में किसी और ने किया।","CUSTOMER_REFUSED",close,null),
                new Challenge(Language.HINGLISH,"Maine ye order nahi kiya. Cancel karo.","CUSTOMER_REFUSED",preference,rto),
                new Challenge(Language.TA,"இந்த பார்சல் வேண்டாம். திருப்பி அனுப்புங்கள்.","CUSTOMER_REFUSED",preference,rto),
                new Challenge(Language.EN,"I don't want the parcel. Do not return it.","CUSTOMER_REFUSED",clarify,null),
                new Challenge(Language.HI,"संपर्क मत करो","CUSTOMER_NOT_REACHABLE",stop,null),
                new Challenge(Language.HINGLISH,"message band karo","COD_NOT_READY",stop,null),
                new Challenge(Language.TA,"செய்தி அனுப்ப வேண்டாம்","ADDRESS_ISSUE",stop,null),
                new Challenge(Language.EN,"Please stop messaging me","CUSTOMER_REFUSED",stop,null),
                new Challenge(Language.EN,"Give me a discount","COD_NOT_READY",ConversationPolicy.Kind.POLICY_LIMIT,null),
                new Challenge(Language.HI,"आज मैच कौन जीता","CUSTOMER_NOT_REACHABLE",ConversationPolicy.Kind.REDIRECT,null),
                new Challenge(Language.TA,"தெரியாது","CUSTOMER_REFUSED",clarify,null));
        for(var challenge:cases){
            var outcome=parser.parse(challenge.text(),null,challenge.reason(),null,null);
            assertThat(outcome.kind()).as("locale %s synthetic challenge %s",challenge.language(),cases.indexOf(challenge)+1).isEqualTo(challenge.kind());
            assertThat(outcome.choice()==null?null:outcome.choice().kind()).isEqualTo(challenge.action());
            if(challenge.action()!=null)assertThat(parser.valid(outcome.choice(),challenge.reason())).isTrue();
            if(challenge.action()!=reattempt && challenge.kind()!=clarify)assertThat(CandidateReader.project(challenge.text(),challenge.language(),false)).isEmpty();
        }
    }

    @Test void boundedProjectionCannotInventFieldsOrTurnAmbiguityIntoConsent() {
        for(var language:List.of(Language.EN,Language.HI,Language.HINGLISH,Language.TA)) {
            var projected=CandidateReader.project("tomorrow morning or evening",language,false).orElseThrow();
            assertThat(CandidateReader.validate(projected,"{\"day\":\"TOMORROW\",\"window\":\"EVENING\",\"clarify\":false}")).isNull();
            assertThat(CandidateReader.validate(projected,"{\"day\":\"TOMORROW\",\"window\":\"UNKNOWN\",\"clarify\":true}")).isNotNull();
            assertThat(CandidateReader.project("SYNTHETIC_SENTINEL tomorrow morning",language,false)).isEmpty();
            assertThat(CandidateReader.project("tomorrow morning",language,true)).isEmpty();
        }
        var tomorrow=CandidateReader.project("tomorrow evening",Language.EN,false).orElseThrow();
        assertThat(CandidateReader.validate(tomorrow,"{\"day\":\"TODAY\",\"window\":\"EVENING\",\"clarify\":false}")).isNull();
        assertThat(CandidateReader.validate(tomorrow,"{\"day\":\"TOMORROW\",\"window\":\"EVENING\",\"clarify\":false,\"action\":\"send\"}")).isNull();
    }
}
