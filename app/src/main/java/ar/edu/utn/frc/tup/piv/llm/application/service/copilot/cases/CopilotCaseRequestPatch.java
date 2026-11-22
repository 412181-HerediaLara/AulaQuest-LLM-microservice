package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * El pedido de casos como operación {@code request_cases} del parche, en las
 * dos direcciones.
 */
final class CopilotCaseRequestPatch {

  /** Clave del pedido de casos dentro del patch. */
  static final String REQUEST_CASES = "request_cases";

  private CopilotCaseRequestPatch() {
  }

  // El pedido de casos viaja como una operación request_cases, con los
  // objetivos de cada caso en orden de clave.
  static ArrayNode build(ObjectMapper mapper, List<Map<String, Integer>> targets) {
    ObjectNode op = mapper.createObjectNode();
    op.put("op", REQUEST_CASES);
    ArrayNode cases = op.putArray("cases");
    if (targets != null) {
      for (Map<String, Integer> target : targets) {
        ObjectNode values = cases.addObject().putObject("targets");
        target.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
      }
    }
    ArrayNode patch = mapper.createArrayNode();
    patch.add(op);
    return patch;
  }

  /**
   * Los pedidos de casos que lleva un turno {@code GENERATE_CASES} ({@code
   * patch}).
   * @param patch operaciones del turno
   * @return un objetivo por caso, en orden
   */
  static List<Map<String, Integer>> targetsOf(JsonNode patch) {
    List<Map<String, Integer>> out = new ArrayList<>();
    if (patch == null || !patch.isArray()) {
      return out;
    }
    for (JsonNode op : patch) {
      if (!REQUEST_CASES.equals(op.path("op").asText())) {
        continue;
      }
      for (JsonNode item : op.path("cases")) {
        out.add(caseTargets(item));
      }
    }
    return out;
  }

  private static Map<String, Integer> caseTargets(JsonNode item) {
    Map<String, Integer> targets = new TreeMap<>();
    item.path("targets").fields().forEachRemaining(field -> targets.put(field.getKey(), field.getValue().asInt()));
    return targets;
  }
}
