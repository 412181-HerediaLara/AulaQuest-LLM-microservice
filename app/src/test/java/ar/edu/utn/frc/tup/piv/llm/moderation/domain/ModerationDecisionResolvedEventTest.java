package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** El contrato AsyncAPI marca decision (ALLOW|BLOCK), severity (LOW|MEDIUM|HIGH) y decision_id como obligatorios;
 * category va solo con BLOCK: el record lo exige. */
class ModerationDecisionResolvedEventTest {

    private static ModerationDecisionResolvedEvent event(String decision, String severity, String category, UUID id) {
        return new ModerationDecisionResolvedEvent("m", decision, severity, category, id, null);
    }

    @Test
    void acceptsAllowWithoutCategoryAndBlockWithIt() {
        assertThat(event("ALLOW", "LOW", null, UUID.randomUUID()).decision()).isEqualTo("ALLOW");
        assertThat(event("BLOCK", "MEDIUM", "OFFENSIVE", UUID.randomUUID()).category()).isEqualTo("OFFENSIVE");
        assertThat(event("BLOCK", "HIGH", "THREAT", UUID.randomUUID()).severity()).isEqualTo("HIGH");
    }

    /** Must fail if PENDING can be published as a final verdict: chat would treat it as resolved. */
    @Test
    void rejectsPendingAndUnknownDecisions() {
        assertThatThrownBy(() -> event("PENDING", "MEDIUM", "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event(null, "MEDIUM", "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingOrNonWireSeverity() {
        assertThatThrownBy(() -> event("BLOCK", null, "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event("BLOCK", " ", "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        // The stored Spanish value must be translated before it reaches the event.
        assertThatThrownBy(() -> event("BLOCK", "MEDIA", "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Must fail if a BLOCK leaves without category or an ALLOW leaves with one (contract section 3.3). */
    @Test
    void categoryTravelsOnlyWithBlock() {
        assertThatThrownBy(() -> event("BLOCK", "MEDIUM", null, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event("ALLOW", "LOW", "OFFENSIVE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnUnknownCategory() {
        assertThatThrownBy(() -> event("BLOCK", "MEDIUM", "NOPE", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresDecisionIdAndMessageId() {
        assertThatThrownBy(() -> event("BLOCK", "MEDIUM", "OFFENSIVE", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModerationDecisionResolvedEvent(" ", "BLOCK", "MEDIUM", "OFFENSIVE", UUID.randomUUID(), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultsTheTimestamp() {
        assertThat(event("BLOCK", "MEDIUM", "OFFENSIVE", UUID.randomUUID()).resolvedAt()).isNotNull();
    }
}
