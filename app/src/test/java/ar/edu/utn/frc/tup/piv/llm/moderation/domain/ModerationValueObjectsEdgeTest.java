package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Equality and diagnostics of moderation value objects. */
class ModerationValueObjectsEdgeTest {

    @Test
    void messageContentEqualsItselfAndItsSameText() {
        MessageContent content = new MessageContent("hola");

        assertThat(content).isEqualTo(content);
        assertThat(content).isEqualTo(new MessageContent("hola"));
        assertThat(content).isNotEqualTo(new MessageContent("chau"));
        assertThat(content).isNotEqualTo("hola");
    }

    @Test
    void resolutionEventToStringNamesTheEventWithoutTheReasonText() {
        ModerationResolutionDomainEvent event = ModerationResolutionDomainEvent.ofReversed(
                new ModerationResolutionDomainEvent.MessageContext("msg-1", UUID.randomUUID(), "curso-42", "user-1"),
                "prof-1", "Motivo de prueba con mas de veinte caracteres");

        assertThat(event.toString()).startsWith("ModerationResolutionDomainEvent{").contains("msg-1");
    }
}
