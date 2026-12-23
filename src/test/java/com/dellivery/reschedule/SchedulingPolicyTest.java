package com.dellivery.reschedule;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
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
}
