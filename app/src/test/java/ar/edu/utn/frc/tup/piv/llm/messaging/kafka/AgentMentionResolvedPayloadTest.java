package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fija el wire de AGENT_MENTION_RESOLVED: los campos enriquecidos de la cita
 * viajan en snake_case y se omiten cuando son nulos (SDD 09, D6). */
class AgentMentionResolvedPayloadTest {

  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

  private static AgentMentionResolvedPayload payload(AgentMentionResolvedPayload.Citation citation) {
    return new AgentMentionResolvedPayload(
        UUID.randomUUID(),
        "CHAT",
        UUID.randomUUID(),
        new AgentMentionResolvedPayload.Place("COURSE_CHANNEL", "place-1", "msg-1"),
        "ANSWERED",
        "Una pila es LIFO.",
        List.of(citation),
        null,
        OffsetDateTime.parse("2026-10-29T12:00:00Z"),
        null);
  }

  @Test
  void enrichedCitationFieldsUseSnakeCaseWireNames() throws Exception {
    var citation = new AgentMentionResolvedPayload.Citation(
        UUID.randomUUID(), "apunte.pdf", 3, 0, "Una pila es LIFO.", "TEXT", 0.82);

    JsonNode node = json.readTree(json.writeValueAsString(payload(citation)));
    JsonNode wireCitation = node.get("citations").get(0);

    assertThat(wireCitation.get("page_type").asText()).isEqualTo("TEXT");
    assertThat(wireCitation.get("similarity").asDouble()).isEqualTo(0.82);
    assertThat(wireCitation.has("pageType")).isFalse();
    assertThat(wireCitation.has("document_id")).isTrue();
  }

  @Test
  void nullEnrichmentIsOmittedFromTheWire() throws Exception {
    var citation = new AgentMentionResolvedPayload.Citation(
        UUID.randomUUID(), "apunte.pdf", 3, 0, "Una pila es LIFO.");

    JsonNode node = json.readTree(json.writeValueAsString(payload(citation)));
    JsonNode wireCitation = node.get("citations").get(0);

    assertThat(wireCitation.has("page_type")).isFalse();
    assertThat(wireCitation.has("similarity")).isFalse();
    assertThat(wireCitation.get("document_name").asText()).isEqualTo("apunte.pdf");
  }
}
