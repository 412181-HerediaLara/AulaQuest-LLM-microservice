package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Las reglas que un evaluador cita en {@code rules}, separadas entre las que
 * existen en la corrida y las que no.
 * @param valid ids tal como figuran en la corrida, sin repetir
 * @param discarded ids citados que no existen en la corrida */
record RuleCitations(List<String> valid, List<String> discarded) {
  /** @param node arreglo {@code rules} de la respuesta, o nulo si no vino
   * @param ruleIds ids de la corrida; nulo para no validar
   * @return lo citado, con "p1" válido como "P1"; un valor que no es un
   *     arreglo de textos no cita nada, porque las reglas son opcionales */
  static RuleCitations read(JsonNode node, Collection<String> ruleIds) {
    List<String> valid = new ArrayList<>();
    List<String> discarded = new ArrayList<>();
    for (String id : said(node)) {
      String known = ruleIds == null ? id : canonical(id, ruleIds);
      if (known == null) {
        discarded.add(id);
      } else if (!valid.contains(known)) {
        valid.add(known);
      }
    }
    return new RuleCitations(valid, discarded);
  }

  // Los ids que dijo el modelo, sin repetir.
  private static List<String> said(JsonNode node) {
    List<String> said = new ArrayList<>();
    if (node != null && node.isArray()) {
      node.forEach(id -> {
        String text = id.isTextual() ? id.asText().strip() : "";
        if (!text.isEmpty() && !said.contains(text)) {
          said.add(text);
        }
      });
    }
    return said;
  }

  // El id tal como figura en la corrida; nulo si no existe.
  private static String canonical(String id, Collection<String> ruleIds) {
    return ruleIds.stream().filter(known -> known.equalsIgnoreCase(id)).findFirst().orElse(null);
  }
}
