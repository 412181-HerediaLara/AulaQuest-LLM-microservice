package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.yaml.snakeyaml.Yaml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Contrato: cada clave que {@link ModerationEventPublisher} mete en el payload de un evento de moderación debe estar
 * declarada en {@code docs/contracts/llm-service.asyncapi.yaml}, y todo campo {@code required} del contrato debe
 * emitirse. Evita que un cambio del YAML (o del publicador) deje al productor y al contrato desalineados.
 */
class ModerationEventsAsyncApiContractTest {

    private static final Path CONTRACT = findContract();

    private final KafkaEventProducer producer = mock(KafkaEventProducer.class);
    private final ModerationEventPublisher publisher =
            new ModerationEventPublisher(mock(ApplicationEventPublisher.class), mock(ModerationNotificationClient.class), producer);

    /** Sube desde el directorio de trabajo hasta encontrar docs/contracts: sirve desde la raíz, desde app/ o un IDE. */
    private static Path findContract() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve("docs").resolve("contracts").resolve("llm-service.asyncapi.yaml");
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No se encontró docs/contracts/llm-service.asyncapi.yaml");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> payloadSchema(String schemaName) throws IOException {
        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(CONTRACT)) {
            root = new Yaml().load(in);
        }
        Map<String, Object> components = (Map<String, Object>) root.get("components");
        Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        Map<String, Object> schema = (Map<String, Object>) schemas.get(schemaName);
        assertThat(schema).as("schema %s declared under components.schemas", schemaName).isNotNull();
        List<Map<String, Object>> allOf = (List<Map<String, Object>>) schema.get("allOf");
        Map<String, Object> properties = (Map<String, Object>) allOf.get(1).get("properties");
        return (Map<String, Object>) properties.get("payload");
    }

    @SuppressWarnings("unchecked")
    private static Set<String> declaredKeys(Map<String, Object> payload) {
        return ((Map<String, Object>) payload.get("properties")).keySet();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> emittedPayload(String eventType) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(producer).enqueue(eq("llm.events"), any(), eq(eventType), payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    /** Must fail if a field the producer emits (e.g. resolutionReason) is missing from the contract. */
    @Test
    void messageUnblockedPayloadMatchesTheContract() throws IOException {
        publisher.publishMessageUnblocked(ModerationResolutionDomainEvent.ofReversed(
                new ModerationResolutionDomainEvent.MessageContext("msg-1", UUID.randomUUID(), "curso-42", "user-1"),
                "prof-1", "Motivo de prueba con más de veinte caracteres"));

        Map<String, Object> emitted = emittedPayload("MESSAGE_UNBLOCKED");
        Map<String, Object> schema = payloadSchema("MessageUnblockedEvent");

        assertThat(declaredKeys(schema)).containsAll(emitted.keySet());
        @SuppressWarnings("unchecked")
        List<String> required = (List<String>) schema.get("required");
        assertThat(emitted.keySet()).containsAll(required);
    }

    /** Must fail if the expiry event the producer emits drifts from the AsyncAPI (contract section 5.2). */
    @Test
    void moderationDecisionExpiredPayloadMatchesTheContract() throws IOException {
        publisher.publishDecisionExpired(new ModerationDecisionExpiredEvent("msg-1", UUID.randomUUID(), null));

        Map<String, Object> emitted = emittedPayload("MODERATION_DECISION_EXPIRED");
        Map<String, Object> schema = payloadSchema("ModerationDecisionExpiredEvent");

        assertThat(declaredKeys(schema)).containsAll(emitted.keySet());
        @SuppressWarnings("unchecked")
        List<String> required = (List<String>) schema.get("required");
        assertThat(emitted.keySet()).containsAll(required);
    }

    /** Every moderation payload key is snake_case: it is the project rule for what crosses between teams. */
    @Test
    void moderationPayloadKeysAreSnakeCase() {
        publisher.publishDecisionResolved(
                new ModerationDecisionResolvedEvent("msg-1", "BLOCK", "HIGH", "THREAT", UUID.randomUUID(), null));
        publisher.publishDecisionExpired(new ModerationDecisionExpiredEvent("msg-2", UUID.randomUUID(), null));

        assertThat(emittedPayload("MODERATION_DECISION_RESOLVED").keySet()).allMatch(k -> k.matches("[a-z]+(_[a-z]+)*"));
        assertThat(emittedPayload("MODERATION_DECISION_EXPIRED").keySet()).allMatch(k -> k.matches("[a-z]+(_[a-z]+)*"));
    }

    @Test
    void moderationDecisionResolvedPayloadMatchesTheContract() throws IOException {
        publisher.publishDecisionResolved(
                new ModerationDecisionResolvedEvent("msg-1", "BLOCK", "MEDIUM", "OFFENSIVE", UUID.randomUUID(), null));

        Map<String, Object> emitted = emittedPayload("MODERATION_DECISION_RESOLVED");
        Map<String, Object> schema = payloadSchema("ModerationDecisionResolvedEvent");

        assertThat(declaredKeys(schema)).containsAll(emitted.keySet());
        @SuppressWarnings("unchecked")
        List<String> required = (List<String>) schema.get("required");
        assertThat(emitted.keySet()).containsAll(required);
    }
}
