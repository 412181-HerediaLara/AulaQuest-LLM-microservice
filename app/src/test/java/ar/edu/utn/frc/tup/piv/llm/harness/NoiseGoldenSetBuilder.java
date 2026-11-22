package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Arma golden sets de ruido puro para el arnés de WS-J.
 *
 * <p>La referencia de cada caso es la mediana, por dimensión, de corridas previas del mismo modelo
 * y configuración. Como el modelo "coincide consigo mismo" por construcción, cualquier rechazo de
 * una corrida sobre este set es un falso negativo por ruido. El sesgo frente al docente se mide
 * aparte, con sets de referencia TEACHER. Todas las referencias se marcan {@code MODEL_ACCEPTED}.
 */
public final class NoiseGoldenSetBuilder {

  private static final ObjectMapper JSON = new ObjectMapper();

  private NoiseGoldenSetBuilder() {
  }

  /**
   * Devuelve una copia del bundle con {@code reference_scores} reemplazados por la mediana de las
   * corridas previas de cada caso.
   *
   * @param bundle bundle COURSE o CHALLENGE con {@code golden_cases}
   * @param priorRuns por caso (mismo orden que {@code golden_cases}), la lista de corridas previas,
   *     cada una con las notas por dimensión; debe haber al menos una corrida por caso
   * @return bundle nuevo, el original no se modifica
   */
  public static ObjectNode build(ObjectNode bundle, List<List<Map<String, Integer>>> priorRuns) {
    ArrayNode cases = (ArrayNode) bundle.get("golden_cases");
    if (cases == null || cases.isEmpty()) {
      throw new IllegalArgumentException("el bundle no tiene golden_cases");
    }
    if (priorRuns.size() != cases.size()) {
      throw new IllegalArgumentException("priorRuns debe tener una entrada por caso");
    }
    ObjectNode result = bundle.deepCopy();
    ArrayNode resultCases = (ArrayNode) result.get("golden_cases");
    for (int i = 0; i < resultCases.size(); i++) {
      List<Map<String, Integer>> runs = priorRuns.get(i);
      if (runs == null || runs.isEmpty()) {
        throw new IllegalArgumentException("caso " + i + " sin corridas previas");
      }
      ObjectNode caseNode = (ObjectNode) resultCases.get(i);
      ObjectNode reference = JSON.createObjectNode();
      ObjectNode source = JSON.createObjectNode();
      for (String dimension : dimensionKeys(bundle)) {
        reference.put(dimension, medianOf(runs, dimension));
        source.put(dimension, "MODEL_ACCEPTED");
      }
      caseNode.set("reference_scores", reference);
      caseNode.set("score_source", source);
    }
    return result;
  }

  /**
   * Mediana de una dimensión sobre las corridas. Con cantidad par se promedian las dos centrales
   * y se redondea hacia arriba.
   *
   * @param runs corridas con notas por dimensión
   * @param dimension clave de la dimensión
   * @return mediana entera
   */
  static int medianOf(List<Map<String, Integer>> runs, String dimension) {
    List<Integer> values = new ArrayList<>();
    for (Map<String, Integer> run : runs) {
      Integer value = run.get(dimension);
      if (value == null) {
        throw new IllegalArgumentException("falta la dimensión " + dimension + " en una corrida");
      }
      values.add(value);
    }
    values.sort(null);
    int n = values.size();
    if (n % 2 == 1) {
      return values.get(n / 2);
    }
    return (int) Math.ceil((values.get(n / 2 - 1) + values.get(n / 2)) / 2.0);
  }

  private static List<String> dimensionKeys(ObjectNode bundle) {
    List<String> keys = new ArrayList<>();
    for (var dimension : bundle.get("dimensions")) {
      keys.add(dimension.get("key").asText());
    }
    return keys;
  }
}
