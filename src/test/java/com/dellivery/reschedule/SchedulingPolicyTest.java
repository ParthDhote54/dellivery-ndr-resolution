package com.dellivery.reschedule;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.dellivery.reschedule.SchedulingPolicy.Kind;

class SchedulingPolicyTest {
    private final SchedulingPolicy policy = new SchedulingPolicy(
            Clock.fixed(Instant.parse("2026-12-25T19:30:00Z"), ZoneOffset.UTC));

    @Test
    void usesIstRolloverAndBlocksSundayAndUnknownSameDayCutoff() {
        assertThat(policy.allowed(policy.parse("today morning", null).choice())).isFalse();
        assertThat(policy.allowed(policy.parse("tomorrow evening", null).choice())).isFalse();
        assertThat(policy.allowed(policy.parse("2026-12-28 evening", null).choice())).isTrue();
        assertThat(policy.allowed(policy.parse("2026-12-29 afternoon", null).choice())).isTrue();
        assertThat(policy.allowed(policy.parse("2026-12-30 evening", null).choice())).isFalse();
    }

    @Test
    void consentIsExplicitAndDisambiguatesCurrentRevision() {
        assertThat(policy.parse("yes", null).kind()).isEqualTo(Kind.CLARIFY);
        assertThat(policy.parse("kal morning", null).kind()).isEqualTo(Kind.CLARIFY);
        assertThat(policy.parse("please stop delaying my parcel", null).kind()).isEqualTo(Kind.CLARIFY);
        assertThat(policy.parse(" STOP ", null).kind()).isEqualTo(Kind.STOP);
        var confirmation = policy.parse("confirm 2 2026-12-28 evening", null);
        assertThat(confirmation.kind()).isEqualTo(Kind.CONFIRM);
        assertThat(confirmation.revision()).isEqualTo(2);
    }

    @Test
    void configuredWindowsCloseAtTheirOwnIstCutoffs() {
        var cutoffs=List.of("2026-12-26T03:30:00Z","2026-12-26T07:30:00Z","2026-12-26T11:30:00Z");
        var date=LocalDate.parse("2026-12-26");
        var slots=SchedulingPolicy.Slot.values();
        for(int i=0;i<slots.length;i++){
            var cutoff=Instant.parse(cutoffs.get(i));
            var choice=new SchedulingPolicy.Choice(date,slots[i]);
            assertThat(at(cutoff.minusNanos(1)).allowed(choice)).isTrue();
            assertThat(at(cutoff).allowed(choice)).isFalse();
            assertThat(at(cutoff.plusNanos(1)).allowed(choice)).isFalse();
        }
        assertThat(at(Instant.parse(cutoffs.getFirst())).availableSlots(date))
                .containsExactly(SchedulingPolicy.Slot.AFTERNOON,SchedulingPolicy.Slot.EVENING);
    }

    @Test
    void offersOnlyEligibleDatesAndConfiguredWindowsAcrossIstMidnight() {
        var midnight=Instant.parse("2026-12-25T18:30:00Z");
        var saturday=LocalDate.parse("2026-12-26");
        var partial=SchedulingPolicy.fromCutoffs(Clock.fixed(midnight,ZoneOffset.UTC),"evening=17:00");
        assertThat(at(midnight.minusNanos(1)).availableSlots(saturday)).containsExactly(SchedulingPolicy.Slot.values());
        assertThat(partial.availableSlots(saturday)).containsExactly(SchedulingPolicy.Slot.EVENING);
        assertThat(partial.availableSlots(saturday.minusDays(1))).isEmpty();
        assertThat(partial.availableSlots(saturday.plusDays(1))).isEmpty();
        assertThat(partial.availableSlots(saturday.plusDays(2))).containsExactly(SchedulingPolicy.Slot.values());
        assertThat(partial.availableSlots(saturday.plusDays(4))).isEmpty();
        assertThat(at(Instant.parse("2026-12-27T03:00:00Z")).availableSlots(saturday.plusDays(1))).isEmpty();
        assertThatThrownBy(()->SchedulingPolicy.fromCutoffs(Clock.systemUTC(),"morning=09:00,morning=10:00"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->SchedulingPolicy.fromCutoffs(Clock.systemUTC(),"evening=24:00"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recognizesTodayAndRendersOnlyAvailableOptionsInFourLanguages() {
        var calendar=at(Instant.parse("2026-12-26T08:00:00Z"));
        var days=List.of("today","आज","aaj","இன்று");
        var languages=List.of(Language.EN,Language.HI,Language.HINGLISH,Language.TA);
        for(int i=0;i<days.size();i++){
            var day=CustomerConversation.requestedDay(days.get(i),calendar);
            var language=languages.get(i);
            var preferred=days.get(i)+" "+language.windowLabel(SchedulingPolicy.Slot.EVENING);
            var message=CustomerConversation.requestWindow(day,language,calendar.availableSlots(day));
            assertThat(day).isEqualTo(calendar.today());
            assertThat(calendar.allowed(calendar.parse(Language.scheduleWords(preferred),null).choice())).isTrue();
            assertThat(message).contains(language.windowLabel(SchedulingPolicy.Slot.EVENING))
                    .doesNotContain(language.windowLabel(SchedulingPolicy.Slot.MORNING),
                            language.windowLabel(SchedulingPolicy.Slot.AFTERNOON));
        }
    }

    private static SchedulingPolicy at(Instant instant) {
        return SchedulingPolicy.fromCutoffs(Clock.fixed(instant,ZoneOffset.UTC),"morning=09:00,afternoon=13:00,evening=17:00");
    }
}
