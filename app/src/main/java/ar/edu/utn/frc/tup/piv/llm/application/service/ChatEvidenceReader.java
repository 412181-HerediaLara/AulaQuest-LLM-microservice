package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatTurn;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Convierte la transcripción de un intento cerrado en la evidencia que usa el
 * motor de reglas. El dominio no conoce Jackson: la lectura vive acá.
 */
public final class ChatEvidenceReader {

  private ChatEvidenceReader() { }

  /**
   * Lee los turnos de la transcripción; ignora los que no son un objeto.
   *
   * @param transcript transcripción tal cual llegó; puede ser null
   * @return la evidencia; vacía si no hay turnos
   */
  public static ChatEvidence read(JsonNode transcript) {
    List<ChatTurn> turns = new ArrayList<>();
    if (transcript != null && transcript.isArray()) {
      for (JsonNode node : transcript) {
        if (node.isObject()) {
          turns.add(turnOf(node));
        }
      }
    }
    return new ChatEvidence(turns);
  }

  private static ChatTurn turnOf(JsonNode node) {
    return new ChatTurn(
        node.path("role").asText(""),
        node.path("content").asText(""),
        instantOf(node.path("at")),
        node.hasNonNull("outcome") ? node.path("outcome").asText() : null);
  }

  private static Instant instantOf(JsonNode at) {
    if (!at.isTextual()) {
      return null;
    }
    try {
      return Instant.parse(at.asText());
    } catch (DateTimeParseException invalid) {
      return null;
    }
  }
}
