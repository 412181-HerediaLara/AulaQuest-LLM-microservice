package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sets de golden del arnés (WS-J): bundles v2 de curso y de desafío con los tres niveles (conducta,
 * ejemplo y nota de referencia) en cada dimensión. Las anclas son obligatorias, así que ningún set
 * ni variante las quita. La variante solo decide si el borrador lleva o no una skill en línea.
 */
final class HarnessGoldenSets {

  /** Skill en línea del arnés: Markdown realista de unos 2.000 caracteres. */
  static final String SKILL_RESOURCE = "/harness/skill-tutoria-socratica.md";

  private static final ObjectMapper JSON = new ObjectMapper();

  private HarnessGoldenSets() {
  }

  /**
   * @param name nombre del set, por ejemplo {@code course-recursion}
   * @return bundle v2 del set, tal cual está en el recurso
   */
  static ObjectNode load(String name) {
    try (InputStream in = HarnessGoldenSets.class.getResourceAsStream("/harness/set-" + name + ".json")) {
      if (in == null) {
        throw new IllegalStateException("No existe el set " + name);
      }
      return (ObjectNode) JSON.readTree(in);
    } catch (IOException failure) {
      throw new IllegalStateException("No se pudo leer el set " + name, failure);
    }
  }

  /** @return Markdown de la skill en línea */
  static String skillMarkdown() {
    try (InputStream in = HarnessGoldenSets.class.getResourceAsStream(SKILL_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Falta el recurso " + SKILL_RESOURCE);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException failure) {
      throw new IllegalStateException("No se pudo leer la skill del arnés", failure);
    }
  }

  /**
   * Arma el bundle de una corrida.
   *
   * @param base set base (no se modifica)
   * @param skills true para adjuntar la skill en línea; false para no adjuntar ninguna
   * @param references notas de referencia por caso y corrida (casos × corridas) para el set de ruido,
   *     o nulo para dejar las notas del docente
   * @return bundle listo para crear el borrador
   */
  static ObjectNode bundle(ObjectNode base, boolean skills, List<List<Map<String, Integer>>> references) {
    ObjectNode bundle = references == null ? base.deepCopy() : NoiseGoldenSetBuilder.build(base, references);
    bundle.remove("skills");
    if (skills) {
      bundle.putArray("skills").addObject().put("name", "Guía de tutoría socrática")
          .put("markdown", skillMarkdown());
    }
    ObjectNode context = (ObjectNode) bundle.get("context");
    context.put("rubric_name", "HARNESS " + UUID.randomUUID());
    if ("CHALLENGE".equals(bundle.path("kind").asText())) {
      bundle.put("challenge_id", UUID.randomUUID().toString());
    }
    return bundle;
  }

  /**
   * @param bundle set con {@code golden_cases}
   * @return texto con el que se reconoce cada caso en el prompt (su primer mensaje), en orden
   */
  static List<String> snippets(ObjectNode bundle) {
    List<String> snippets = new ArrayList<>();
    for (JsonNode caseNode : bundle.get("golden_cases")) {
      snippets.add(caseNode.get("transcript").get(0).get("content").asText());
    }
    return snippets;
  }

  /**
   * @param bundle set con {@code golden_cases}
   * @return notas del docente por caso, en orden
   */
  static List<Map<String, Integer>> teacherScores(ObjectNode bundle) {
    List<Map<String, Integer>> all = new ArrayList<>();
    for (JsonNode caseNode : bundle.get("golden_cases")) {
      Map<String, Integer> scores = new LinkedHashMap<>();
      caseNode.get("reference_scores").fields().forEachRemaining(e -> scores.put(e.getKey(), e.getValue().asInt()));
      all.add(scores);
    }
    return all;
  }

  /**
   * Transpone corridas × casos a casos × corridas, como lo pide {@link NoiseGoldenSetBuilder}.
   *
   * @param runs por corrida, las notas de cada caso
   * @param caseCount cantidad de casos del set
   * @return por caso, las notas de cada corrida
   */
  static List<List<Map<String, Integer>>> byCase(List<List<Map<String, Integer>>> runs, int caseCount) {
    List<List<Map<String, Integer>>> byCase = new ArrayList<>();
    for (int i = 0; i < caseCount; i++) {
      List<Map<String, Integer>> perRun = new ArrayList<>();
      for (List<Map<String, Integer>> run : runs) {
        perRun.add(run.get(i));
      }
      byCase.add(perRun);
    }
    return byCase;
  }

  /** @return true si todas las dimensiones del bundle traen los tres niveles completos */
  static boolean hasAllAnchors(ObjectNode bundle) {
    ArrayNode dimensions = (ArrayNode) bundle.get("dimensions");
    for (JsonNode dimension : dimensions) {
      for (String level : List.of("low", "medium", "high")) {
        JsonNode node = dimension.path("levels").path(level);
        if (!node.hasNonNull("behavior") || !node.hasNonNull("example") || !node.hasNonNull("reference_score")) {
          return false;
        }
      }
    }
    return true;
  }
}
