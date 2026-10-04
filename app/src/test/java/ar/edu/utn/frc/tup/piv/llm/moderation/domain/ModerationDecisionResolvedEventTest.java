package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** El contrato AsyncAPI marca decision (ALLOW|BLOCK) y severity como obligatorias: el record lo exige. */
class ModerationDecisionResolvedEventTest {

    @Test
    void acceptsAllowAndBlock() {
        assertThat(new ModerationDecisionResolvedEvent("m", "ALLOW", "BAJA", UUID.randomUUID(), null).decision()).isEqualTo("ALLOW");
        assertThat(new ModerationDecisionResolvedEvent("m", "BLOCK", "MEDIA", UUID.randomUUID(), null).decision()).isEqualTo("BLOCK");
    }

    /** Must fail if PENDING can be published as a final verdict: chat would treat it as resolved. */
    @Test
    void rejectsPendingAndUnknownDecisions() {
        assertThatThrownBy(() -> new ModerationDecisionResolvedEvent("m", "PENDING", "MEDIA", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModerationDecisionResolvedEvent("m", null, "MEDIA", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingSeverity() {
        assertThatThrownBy(() -> new ModerationDecisionResolvedEvent("m", "BLOCK", null, UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModerationDecisionResolvedEvent("m", "BLOCK", " ", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failClosedDecisionIsADefaultBlockDistinguishableFromAContentBlock() {
        ModerationDecision block = ModerationDecision.failClosed("m", "h");

        assertThat(block.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(block.getSeverity()).isEqualTo("MEDIA");
        assertThat(block.getReasonCode()).isEqualTo(ModerationReasonCode.ENGINE_UNAVAILABLE);
        assertThat(block.getClassifierUsed()).isEqualTo("none");
        assertThat(block.getDegradationReason()).isEqualTo(ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
        assertThat(block.getIncidentId()).isNotNull();
    }
}
