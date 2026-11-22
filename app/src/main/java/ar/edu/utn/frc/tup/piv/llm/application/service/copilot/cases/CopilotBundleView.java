package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotBundleCheck;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Lectura y copia del borrador del bundle: claves, dimensiones, casos y
 * textos del desafío.
 */
final class CopilotBundleView {

  private CopilotBundleView() {
  }

  /**
   * @param bundle borrador
   * @return las claves de las dimensiones, en orden
   */
  static List<String> keysOf(JsonNode bundle) {
    List<String> keys = new ArrayList<>();
    for (JsonNode dimension : dimensionsOf(bundle)) {
      keys.add(dimension.path("key").asText());
    }
    return keys;
  }

  /**
   * @param bundle borrador
   * @return las dimensiones del borrador, o una lista vacía
   */
  static List<JsonNode> dimensionsOf(JsonNode bundle) {
    List<JsonNode> out = new ArrayList<>();
    JsonNode dimensions = bundle == null ? null : bundle.get("dimensions");
    if (dimensions != null && dimensions.isArray()) {
      dimensions.forEach(out::add);
    }
    return out;
  }

  /**
   * @param bundle borrador
   * @return los casos del borrador ({@code golden_cases}), o un arreglo vacío
   */
  static JsonNode goldenCasesOf(JsonNode bundle) {
    JsonNode cases = bundle == null ? null : bundle.get("golden_cases");
    return cases != null && cases.isArray() ? cases : JsonNodeFactory.instance.arrayNode();
  }

  // El enunciado solo es de un desafío; un curso sin desafío no tiene
  // enunciado.
  static String statementOf(CopilotSession session) {
    return session.challengeId() == null ? null : session.bundleDraft().path("context").path("statement").asText(null);
  }

  static String teacherPromptOf(JsonNode bundle) {
    return bundle.path("teacher_prompt").asText(null);
  }

  // Copia del borrador con los casos agregados al final de golden_cases.
  static JsonNode withCases(JsonNode bundle, List<JsonNode> cases) {
    ObjectNode out = (ObjectNode) bundle.deepCopy();
    ArrayNode target = out.withArray("golden_cases");
    cases.forEach(target::add);
    return out;
  }

  // Mismas dimensiones y misma cantidad de casos: el borrador sigue igual a
  // efectos de reaplicar.
  static boolean sameDraft(JsonNode before, JsonNode after) {
    return keysOf(before).equals(keysOf(after)) && goldenCasesOf(before).size() == goldenCasesOf(after).size();
  }

  // El validador del bundle v2 completo exige al menos 3 casos; un borrador en
  // armado tiene menos. Ese error de cantidad no cuenta aquí (la cantidad la
  // valida el servicio); sí cuenta cualquier error del contenido de un caso.
  static boolean contentIsValid(JsonNode candidate) {
    return CopilotBundleCheck.check(candidate).errors().stream()
        .allMatch(error -> "/golden_cases".equals(error.path()));
  }
}
