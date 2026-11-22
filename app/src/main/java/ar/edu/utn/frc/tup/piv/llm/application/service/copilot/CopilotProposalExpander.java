package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Conflict;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Expande en el parche del docente las operaciones accept_proposal y
 * reject_proposal. Acepta u edita una propuesta pendiente (aplica sus
 * operaciones o las editadas) o la rechaza, y marca su estado en el borrador.
 */
final class CopilotProposalExpander {

  /** Operación que acepta (o edita) una propuesta. */
  private static final String ACCEPT = "accept_proposal";
  /** Operación que rechaza una propuesta. */
  private static final String REJECT = "reject_proposal";
  /** Estado de una propuesta que espera al docente. */
  private static final String PENDING = "PENDING";
  /** Clave del estado de una propuesta. */
  private static final String STATUS = "status";
  /** Clave de las operaciones de una propuesta. */
  private static final String OPS = "ops";
  /** Lista de propuestas en {@code draft_meta}. */
  private static final String PENDING_PROPOSALS = "pending_proposals";

  private CopilotProposalExpander() {
  }

  // Sin operaciones de propuesta, el parche sale igual.
  static JsonNode expand(JsonNode patch, ObjectNode meta) {
    if (patch == null || !patch.isArray()) {
      return patch;
    }
    ArrayNode expanded = JsonNodeFactory.instance.arrayNode();
    for (JsonNode op : patch) {
      String name = op.path("op").asText();
      if (ACCEPT.equals(name) || REJECT.equals(name)) {
        decide(op, name, meta, expanded);
      } else {
        expanded.add(op);
      }
    }
    return expanded;
  }

  // Rechaza la propuesta, o la acepta: sus operaciones (o las editadas) pasan
  // al parche y queda marcada como ACCEPTED o EDITED.
  private static void decide(JsonNode op, String name, ObjectNode meta, ArrayNode expanded) {
    ObjectNode found = pendingProposal(op.path("proposal_id").asText(), meta);
    if (REJECT.equals(name)) {
      found.put(STATUS, "REJECTED");
      return;
    }
    JsonNode selected = op.has(OPS) ? op.get(OPS) : found.path(OPS);
    if (!selected.isArray()) {
      throw new Validation("Operaciones inválidas", "/patch/ops", CopilotSessionService.INVALID_VALUE);
    }
    selected.forEach(expanded::add);
    found.put(STATUS, op.has(OPS) ? "EDITED" : "ACCEPTED");
  }

  // La propuesta con ese id que todavía espera al docente.
  private static ObjectNode pendingProposal(String id, ObjectNode meta) {
    for (JsonNode candidate : meta.path(PENDING_PROPOSALS)) {
      if (id.equals(candidate.path("id").asText()) && PENDING.equals(candidate.path(STATUS).asText())) {
        return (ObjectNode) candidate;
      }
    }
    throw new Conflict("COPILOT_PROPOSAL_NOT_PENDING", "La propuesta ya no está pendiente");
  }
}
