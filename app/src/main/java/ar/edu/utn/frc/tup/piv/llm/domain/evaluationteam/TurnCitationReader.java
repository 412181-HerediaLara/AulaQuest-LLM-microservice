package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import com.fasterxml.jackson.databind.JsonNode;

/** Lee la cita de una dimensión: sin cita no hay nivel. */
final class TurnCitationReader {
  private TurnCitationReader() { }

  static TurnCitation read(String key, JsonNode node, int turnCount) {
    if (node == null || !node.isObject()) {
      throw invalidCitation("Sin cita no hay nivel: falta la cita de " + key);
    }
    JsonNode turn = node.get("turn");
    if (turn == null || !turn.isIntegralNumber() || turn.intValue() < 0) {
      throw invalidCitation("La cita de " + key + " necesita el índice de turno (entero desde 0)");
    }
    if (turnCount >= 0 && turn.intValue() >= turnCount) {
      throw invalidCitation("La cita de " + key + " apunta al turno " + turn.intValue()
          + ", pero la transcripción tiene " + turnCount);
    }
    String text = TurnCitation.excerpt(textOf(node.get("text")));
    if (text.isEmpty()) {
      throw invalidCitation("Sin cita no hay nivel: la cita de " + key + " no trae texto");
    }
    return new TurnCitation(turn.intValue(), text);
  }

  private static String textOf(JsonNode node) {
    return node == null || !node.isTextual() ? null : node.asText();
  }

  private static InvalidModelResponseException invalidCitation(String message) {
    return new InvalidModelResponseException(message);
  }
}
