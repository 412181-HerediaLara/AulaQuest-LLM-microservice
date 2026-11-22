package ar.edu.utn.frc.tup.piv.llm.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Modo {@code golden=generated} del arnés: mide si los casos que genera la propuesta asistida por
 * puntaje objetivo muestran la nota pedida cuando el evaluador los califica. Acá vive la parte pura
 * (pedido de la propuesta, bundle con los casos tal cual llegan y cuentas); el cableado contra el
 * servicio está en {@code CalibrationHarnessRunner}.
 */
final class HarnessGenerated {

  /** Error final de un caso (nota final ponderada) a partir del cual el caso cuenta como fallido. */
  static final double FINAL_ERROR_LIMIT = 10.0;

  /** Cantidad de casos que pide la propuesta (el máximo del producto). */
  static final int CASES_PER_SET = 5;

  private static final ObjectMapper JSON = new ObjectMapper();

  private HarnessGenerated() {
  }

  /**
   * Caso de una propuesta, tal como lo ve el docente al aceptarlo.
   *
   * @param targetLevel nivel buscado (LOW, MEDIUM, HIGH)
   * @param transcript conversación, con {@code role}, {@code content} y {@code position}
   * @param target vector objetivo: es la referencia (score_source TARGET)
   * @param justifications evidencia por dimensión que escribió el generador
   * @param rehearsal ensayo del evaluador del curso sobre el caso (la mediana si hubo varias repeticiones);
   *     vacío si no vino
   * @param attempts intentos de generación del caso (1 si no se regeneró)
   */
  record Case(String targetLevel, JsonNode transcript, Map<String, Integer> target,
      Map<String, String> justifications, Map<String, Integer> rehearsal, int attempts) {

    /** Caso de un solo intento. */
    Case(String targetLevel, JsonNode transcript, Map<String, Integer> target,
        Map<String, String> justifications, Map<String, Integer> rehearsal) {
      this(targetLevel, transcript, target, justifications, rehearsal, 1);
    }

    /** @return true si el caso se regeneró al menos una vez */
    boolean regenerated() {
      return attempts > 1;
    }
  }

  /**
   * Set generado por la propuesta asistida. Se guarda entero para que reanudar no vuelva a generar.
   *
   * @param key proveedor y modelo
   * @param index número de set generado, desde 1
   * @param setName set cuya rúbrica se usó
   * @param proposalId id de la propuesta en el servicio
   * @param attempts propuestas pedidas hasta obtener una completa
   * @param calls llamadas de generación (generador y ensayo), aparte de las de calibración
   * @param tokens tokens de esas llamadas
   * @param cases los casos, en el orden en que llegaron
   * @param at instante de cierre en ISO-8601
   * @param generatorCalls de {@code calls}, las del generador; el resto son del ensayo
   */
  record Generated(String key, int index, String setName, String proposalId, int attempts, long calls,
      long tokens, List<Case> cases, String at, long generatorCalls) {

    /** Sin el desglose de llamadas (checkpoints anteriores). */
    Generated(String key, int index, String setName, String proposalId, int attempts, long calls,
        long tokens, List<Case> cases, String at) {
      this(key, index, setName, proposalId, attempts, calls, tokens, cases, at, 0);
    }

    /** @return llamadas del ensayo del evaluador sobre los casos generados */
    long rehearsalCalls() {
      return calls - generatorCalls;
    }
  }

  /**
   * Resultado de calibrar un set generado.
   *
   * @param key clave de la tanda (proveedor, modelo, golden y variante)
   * @param index número de set generado
   * @param setName set cuya rúbrica se usó
   * @param category PASSED, FAILED_VERDICT, FAILED_TECHNICAL o HARNESS_ERROR
   * @param verdict extracto del veredicto
   * @param medians mediana del evaluador por caso (en el orden del set) y dimensión; vacío si no hay
   * @param at instante de cierre en ISO-8601
   */
  record Measured(String key, int index, String setName, String category, String verdict,
      List<Map<String, Integer>> medians, String at) { }

  /**
   * Pedido de la propuesta asistida, con la rúbrica del set (pesos y anclas) como la manda el front.
   *
   * @param set set base (no se modifica)
   * @return pedido al servicio del generador (forma del contrato retirado)
   */
  static ObjectNode proposalBody(ObjectNode set) {
    ObjectNode body = JSON.createObjectNode();
    body.put("count", CASES_PER_SET);
    body.put("teacher_prompt", set.path("teacher_prompt").asText(""));
    body.putObject("challenge_context").put("statement", statementOf(set));
    ArrayNode dimensions = body.putArray("dimensions");
    for (JsonNode dimension : set.get("dimensions")) {
      ObjectNode out = dimensions.addObject();
      out.put("key", dimension.get("key").asText());
      out.put("name", dimension.get("name").asText());
      out.set("weight", dimension.get("weight"));
      out.put("description", dimension.get("description").asText());
      ObjectNode anchors = out.putObject("anchors");
      for (String level : List.of("low", "medium", "high")) {
        JsonNode source = dimension.path("levels").path(level);
        anchors.putObject(level).put("behavior", source.path("behavior").asText())
            .put("reference_score", source.path("reference_score").asInt())
            .put("example", source.path("example").asText());
      }
    }
    return body;
  }

  /**
   * @param set set base
   * @return enunciado del desafío; los sets de curso no lo traen y se arma con el tema
   */
  static String statementOf(ObjectNode set) {
    JsonNode context = set.path("context");
    if (context.hasNonNull("statement")) {
      return context.get("statement").asText();
    }
    return "Tema " + context.path("topic").asText("general") + " del curso " + context.path("course_name").asText("");
  }

  /**
   * Los casos de la propuesta tal cual llegan, con referencia = vector objetivo y {@code TARGET} en
   * todas las dimensiones: igual que si el docente los aceptara sin tocarlos.
   *
   * @param set set base, del que se toma la rúbrica, el contexto y el prompt del docente
   * @param generated casos generados
   * @param skills true para adjuntar la skill en línea
   * @return bundle listo para crear el borrador
   */
  static ObjectNode bundle(ObjectNode set, Generated generated, boolean skills) {
    ObjectNode base = set.deepCopy();
    boolean challenge = "CHALLENGE".equals(base.path("kind").asText());
    ArrayNode cases = base.putArray("golden_cases");
    for (Case generatedCase : generated.cases()) {
      ObjectNode node = cases.addObject();
      node.put("level_hint", generatedCase.targetLevel());
      if (challenge) {
        node.put("challenge_context", statementOf(set));
      }
      ArrayNode transcript = node.putArray("transcript");
      for (JsonNode turn : generatedCase.transcript()) {
        transcript.addObject().put("role", turn.get("role").asText()).put("content", turn.get("content").asText());
      }
      ObjectNode scores = node.putObject("reference_scores");
      ObjectNode sources = node.putObject("score_source");
      generatedCase.target().forEach((key, value) -> {
        scores.put(key, value);
        sources.put(key, "TARGET");
      });
      ObjectNode reasons = node.putObject("score_justifications");
      generatedCase.justifications().forEach(reasons::put);
    }
    return HarnessGoldenSets.bundle(base, skills, null);
  }

  /**
   * Pesos de la rúbrica de un set, por clave de dimensión, en orden.
   *
   * @param set set base
   * @return peso por clave
   */
  static Map<String, Double> weightsOf(ObjectNode set) {
    Map<String, Double> weights = new LinkedHashMap<>();
    for (JsonNode dimension : set.get("dimensions")) {
      weights.put(dimension.get("key").asText(), dimension.get("weight").asDouble());
    }
    return weights;
  }

  /**
   * Un set ya medido, con lo necesario para las cuentas.
   *
   * @param setName set cuya rúbrica se usó
   * @param weights peso por dimensión
   * @param cases casos generados
   * @param medians mediana del evaluador por caso; vacío si la corrida no terminó con notas
   * @param category categoría de la corrida
   * @param verdict veredicto de la corrida
   */
  record SetOutcome(String setName, Map<String, Double> weights, List<Case> cases,
      List<Map<String, Integer>> medians, String category, String verdict) {

    /** @return true si hay una mediana por caso, así que el set entra en las cifras */
    boolean complete() {
      return !cases.isEmpty() && medians.size() == cases.size();
    }
  }

  /**
   * Cifras de un conjunto de sets.
   *
   * @param sets sets con medianas completas
   * @param cases casos de esos sets
   * @param points pares (caso, dimensión) comparados
   * @param meanBias sesgo medio con signo (evaluador − objetivo)
   * @param mae error absoluto medio
   * @param casesOverLimit casos con error de nota final mayor que {@link #FINAL_ERROR_LIMIT}
   * @param maxErrorByDimension error absoluto máximo por dimensión, como {@code set/dimensión}
   * @param rehearsalCases casos con ensayo
   * @param rehearsalBias sesgo medio ensayo − objetivo; NaN si no hay ensayo
   * @param ranges sesgo y MAE por rango de objetivo (menor que 40, de 40 a 70, mayor que 70)
   * @param maeByDimension MAE por {@code set/dimensión}
   * @param approvedSets sets cuya calibración quedó {@code PASSED}, entre todos los medidos
   * @param generatedCases casos generados en todos los sets, completos o no
   * @param regeneratedCases de esos, los que se regeneraron al menos una vez
   */
  record Summary(int sets, int cases, int points, double meanBias, double mae, int casesOverLimit,
      Map<String, Integer> maxErrorByDimension, int rehearsalCases, double rehearsalBias,
      List<RangeStat> ranges, Map<String, Double> maeByDimension, int approvedSets, int generatedCases,
      int regeneratedCases) { }

  /**
   * Cifras de un rango de objetivo.
   *
   * @param label rango, por ejemplo {@code < 40}
   * @param points pares caso y dimensión del rango
   * @param bias sesgo medio con signo (evaluador − objetivo); NaN si no hay pares
   * @param mae error absoluto medio; NaN si no hay pares
   */
  record RangeStat(String label, int points, double bias, double mae) { }

  /** Rangos de objetivo del reporte, en el orden en que se muestran. */
  static final List<String> RANGES = List.of("< 40", "40 a 70", "> 70");

  /** @param target puntaje objetivo
   * @return el índice de su rango en {@link #RANGES} */
  static int rangeOf(int target) {
    if (target < 40) {
      return 0;
    }
    return target <= 70 ? 1 : 2;
  }

  /**
   * @param outcomes sets medidos; los incompletos no entran
   * @return cifras totales
   */
  static Summary summarize(List<SetOutcome> outcomes) {
    int sets = 0;
    int cases = 0;
    int points = 0;
    int over = 0;
    double sum = 0;
    double sumAbs = 0;
    int rehearsalPoints = 0;
    int rehearsalCases = 0;
    double rehearsalSum = 0;
    Map<String, Integer> maxByDimension = new LinkedHashMap<>();
    Map<String, double[]> byDimension = new LinkedHashMap<>();
    double[][] byRange = new double[RANGES.size()][3];
    int approved = 0;
    int generatedCases = 0;
    int regenerated = 0;
    for (SetOutcome outcome : outcomes) {
      generatedCases += outcome.cases().size();
      regenerated += (int) outcome.cases().stream().filter(Case::regenerated).count();
      if ("PASSED".equals(outcome.category())) {
        approved++;
      }
      if (!outcome.complete()) {
        continue;
      }
      sets++;
      for (int i = 0; i < outcome.cases().size(); i++) {
        Case generated = outcome.cases().get(i);
        Map<String, Integer> median = outcome.medians().get(i);
        cases++;
        if (Math.abs(finalError(outcome.weights(), generated.target(), median)) > FINAL_ERROR_LIMIT) {
          over++;
        }
        boolean rehearsed = false;
        for (Map.Entry<String, Integer> entry : generated.target().entrySet()) {
          Integer evaluated = median.get(entry.getKey());
          if (evaluated == null) {
            continue;
          }
          int error = evaluated - entry.getValue();
          points++;
          sum += error;
          sumAbs += Math.abs(error);
          maxByDimension.merge(outcome.setName() + "/" + entry.getKey(), Math.abs(error), Math::max);
          double[] dimension = byDimension.computeIfAbsent(outcome.setName() + "/" + entry.getKey(),
              unused -> new double[2]);
          dimension[0]++;
          dimension[1] += Math.abs(error);
          double[] range = byRange[rangeOf(entry.getValue())];
          range[0]++;
          range[1] += error;
          range[2] += Math.abs(error);
          Integer rehearsal = generated.rehearsal().get(entry.getKey());
          if (rehearsal != null) {
            rehearsed = true;
            rehearsalPoints++;
            rehearsalSum += rehearsal - entry.getValue();
          }
        }
        if (rehearsed) {
          rehearsalCases++;
        }
      }
    }
    List<RangeStat> ranges = new ArrayList<>();
    for (int i = 0; i < RANGES.size(); i++) {
      double count = byRange[i][0];
      ranges.add(new RangeStat(RANGES.get(i), (int) count, count == 0 ? Double.NaN : byRange[i][1] / count,
          count == 0 ? Double.NaN : byRange[i][2] / count));
    }
    Map<String, Double> maeByDimension = new LinkedHashMap<>();
    byDimension.forEach((name, values) -> maeByDimension.put(name, values[1] / values[0]));
    return new Summary(sets, cases, points, points == 0 ? Double.NaN : sum / points,
        points == 0 ? Double.NaN : sumAbs / points, over, maxByDimension, rehearsalCases,
        rehearsalPoints == 0 ? Double.NaN : rehearsalSum / rehearsalPoints, List.copyOf(ranges),
        maeByDimension, approved, generatedCases, regenerated);
  }

  /**
   * Error con signo de la nota final del caso (evaluador − objetivo), ponderada por los pesos de la
   * rúbrica; es el criterio del veredicto de calibración.
   *
   * @param weights peso por dimensión
   * @param target vector objetivo
   * @param median mediana del evaluador
   * @return nota final del evaluador menos nota final del objetivo
   */
  static double finalError(Map<String, Double> weights, Map<String, Integer> target,
      Map<String, Integer> median) {
    double total = 0;
    double evaluated = 0;
    double wanted = 0;
    for (Map.Entry<String, Integer> entry : target.entrySet()) {
      double weight = weights.getOrDefault(entry.getKey(), 0.0);
      Integer score = median.get(entry.getKey());
      if (score == null) {
        continue;
      }
      total += weight;
      evaluated += weight * score;
      wanted += weight * entry.getValue();
    }
    return total == 0 ? 0 : (evaluated - wanted) / total;
  }

  /**
   * Casos de la propuesta devueltos por el servicio, con el ensayo leído del resultado guardado.
   *
   * @param response respuesta de {@code GET /{proposalId}}
   * @param storedResult resultado guardado del trabajo (con el ensayo), o nulo si no se leyó
   * @return los casos, en orden
   */
  static List<Case> casesOf(JsonNode response, JsonNode storedResult) {
    List<Case> cases = new ArrayList<>();
    int index = 0;
    for (JsonNode item : response.path("items")) {
      JsonNode suggestion = item.path("suggestion");
      Map<String, Integer> target = new LinkedHashMap<>();
      suggestion.path("reference_scores").fields().forEachRemaining(e -> target.put(e.getKey(), e.getValue().asInt()));
      Map<String, String> reasons = new LinkedHashMap<>();
      suggestion.path("score_justifications").fields().forEachRemaining(e -> reasons.put(e.getKey(), e.getValue().asText()));
      Map<String, Integer> rehearsal = new LinkedHashMap<>();
      int attempts = 1;
      if (storedResult != null) {
        JsonNode stored = storedResult.path("cases").path(index);
        attempts = Math.max(1, stored.path("generation").path("attempts").asInt(1));
        JsonNode scores = stored.has("rehearsalScores") ? stored.get("rehearsalScores") : stored.path("rehearsal_scores");
        scores.fields().forEachRemaining(e -> rehearsal.put(e.getKey(), e.getValue().asInt()));
      }
      cases.add(new Case(suggestion.path("target_level").asText(), item.get("transcript"), target, reasons, rehearsal,
          attempts));
      index++;
    }
    return cases;
  }
}
