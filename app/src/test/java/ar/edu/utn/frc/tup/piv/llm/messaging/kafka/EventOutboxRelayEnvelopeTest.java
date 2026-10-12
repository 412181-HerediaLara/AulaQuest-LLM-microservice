package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventOutboxRelayEnvelopeTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID eventId = UUID.randomUUID();

  @Test
  void theBodyIsTheFullEnvelopeOfThePlatformStandard() throws Exception {
    var row = row("{\"attemptId\":\"a-1\",\"score\":77}");

    var body = mapper.readTree(EventOutboxRelay.envelopeJson(row, mapper));

    assertThat(body.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder(
            "event_id", "event_type", "event_version", "timestamp", "producer", "payload");
    assertThat(body.get("event_id").asText()).isEqualTo(eventId.toString());
    assertThat(body.get("event_type").asText()).isEqualTo("SCORE_CALCULATED");
    assertThat(body.get("event_version").isInt()).as("event_version es un entero").isTrue();
    assertThat(body.get("event_version").asInt()).isEqualTo(EventEnvelope.CURRENT_VERSION);
    assertThat(body.get("timestamp").asText()).isEqualTo("2026-09-19T15:00:00Z");
    assertThat(body.get("producer").asText()).isEqualTo("tema-07-llm-service");
  }

  @Test
  void thePayloadIsEmbeddedAsAnObjectNotAsAnEscapedString() throws Exception {
    var body =
        mapper.readTree(
            EventOutboxRelay.envelopeJson(row("{\"attemptId\":\"a-1\",\"score\":77}"), mapper));

    assertThat(body.get("payload").isObject()).isTrue();
    assertThat(body.get("payload").get("score").asInt()).isEqualTo(77);
  }

  @Test
  void aPayloadThatIsNotJsonFailsLoudlyInsteadOfPublishingGarbage() {
    assertThatThrownBy(() -> EventOutboxRelay.envelopeJson(row("no es json"), mapper))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(eventId.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"intento/123", "curso:123", "req 1", "ana@alumno.edu", "petición-1"})
  void printableCorrelationIsNotReplacedWhenPublishing(String requestId) {
    assertThat(EventOutboxRelay.requestId(row("{}", requestId))).isEqualTo(requestId);
  }

  @ParameterizedTest
  @ValueSource(strings = {"req\n1", "req\r1", "req\t1", "req\u00001", "req\u20281"})
  void oldRowsWithControlsUseTheirStableEventId(String requestId) {
    var row = row("{}", requestId);
    assertThat(EventOutboxRelay.requestId(row)).isEqualTo(eventId.toString());
    assertThat(EventOutboxRelay.requestId(row)).isEqualTo(EventOutboxRelay.requestId(row));
  }

  private EventOutboxRepository.OutboxRow row(String payloadJson) {
    return row(payloadJson, null);
  }

  private EventOutboxRepository.OutboxRow row(String payloadJson, String requestId) {
    return new EventOutboxRepository.OutboxRow(
        new EventOutboxRepository.EventIdentity(eventId, KafkaTopics.LLM_EVENTS, "cohorte-1"),
        new EventOutboxRepository.EventMetadata(
            "SCORE_CALCULATED",
            "tema-07-llm-service",
            OffsetDateTime.of(2026, 9, 19, 15, 0, 0, 0, ZoneOffset.UTC)),
        new EventOutboxRepository.Delivery(
            payloadJson, new EventOutboxRepository.OutboxRow.Correlation(requestId, null), 0));
  }
}
