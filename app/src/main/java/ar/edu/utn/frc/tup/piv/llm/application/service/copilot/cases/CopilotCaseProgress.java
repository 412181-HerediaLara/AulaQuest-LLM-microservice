package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;

/**
 * Avance de un turno de generación que no terminó: cuántos de sus casos ya
 * están en el borrador. Va en {@code draft_meta}, junto con los casos, para
 * que el reintento del turno genere solo los que faltan.
 */
final class CopilotCaseProgress {

  private CopilotCaseProgress() {
  }

  /**
   * @param draftMeta {@code draft_meta} de la sesión
   * @param turnId turno de generación
   * @param total casos que pide el turno
   * @return cuántos casos del turno ya están guardados, entre 0 y {@code total}
   */
  static int savedOf(JsonNode draftMeta, UUID turnId, int total) {
    int saved = draftMeta == null ? 0
        : draftMeta.path(CopilotDraftJson.GENERATED_BY_TURN).path(turnId.toString()).asInt(0);
    return Math.max(0, Math.min(saved, total));
  }

  /**
   * Anota en el {@code draft_meta} los casos que suma el turno.
   *
   * @param draftMeta {@code draft_meta} nuevo, que ya conserva lo anterior
   * @param turnId turno de generación
   * @param added casos que este intento agrega al borrador
   * @param complete si el turno terminó con todos sus casos
   */
  static void record(ObjectNode draftMeta, UUID turnId, int added, boolean complete) {
    String key = turnId.toString();
    JsonNode previous = draftMeta.path(CopilotDraftJson.GENERATED_BY_TURN);
    int saved = previous.path(key).asInt(0) + added;
    ObjectNode byTurn = previous.isObject() ? (ObjectNode) previous
        : draftMeta.putObject(CopilotDraftJson.GENERATED_BY_TURN);
    if (complete) {
      byTurn.remove(key);
    } else {
      byTurn.put(key, saved);
    }
    if (byTurn.isEmpty()) {
      draftMeta.remove(CopilotDraftJson.GENERATED_BY_TURN);
    }
  }
}
