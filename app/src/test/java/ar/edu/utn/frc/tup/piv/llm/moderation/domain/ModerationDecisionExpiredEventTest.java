package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Nadie pudo resolver el candidato (contrato, sección 5.2): chat lo manda a revisión manual del docente. */
class ModerationDecisionExpiredEventTest {

    @Test
    void carriesTheMessageAndThePendingDecision() {
        UUID id = UUID.randomUUID();
        OffsetDateTime when = OffsetDateTime.now();

        ModerationDecisionExpiredEvent event = new ModerationDecisionExpiredEvent("m", id, when);

        assertThat(event.messageId()).isEqualTo("m");
        assertThat(event.decisionId()).isEqualTo(id);
        assertThat(event.expiredAt()).isEqualTo(when);
    }

    @Test
    void defaultsTheTimestamp() {
        assertThat(new ModerationDecisionExpiredEvent("m", UUID.randomUUID(), null).expiredAt()).isNotNull();
    }

    @Test
    void requiresMessageIdAndDecisionId() {
        assertThatThrownBy(() -> new ModerationDecisionExpiredEvent(" ", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModerationDecisionExpiredEvent("m", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
