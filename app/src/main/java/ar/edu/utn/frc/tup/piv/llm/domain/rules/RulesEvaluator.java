package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.Measured;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.NotMeasurable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Motor de reglas: evalúa un intento contra la rúbrica del curso sin ningún
 * modelo. Es determinístico: el mismo chat y la misma rúbrica dan siempre la
 * misma nota.
 */
public final class RulesEvaluator {

  /** Versión de las reglas; se publica como modelo del evaluador. */
  public static final String RULES_VERSION = "rules-v1";

  /** Marca para revisión docente de un chat rellenado con palabras clave. */
  public static final String FLAG_KEYWORD_STUFFING = "KEYWORD_STUFFING";

  /** Explicación de una clave que el motor no conoce. */
  public static final String UNKNOWN_RUBRIC_TEXT = "Rúbrica desconocida, no se pudo evaluar.";

  /** Puntaje máximo de un chat rellenado con palabras clave. */
  static final int STUFFING_CAP = 70;

  /** Largo máximo de una justificación, igual al del contrato. */
  private static final int MAX_JUSTIFICATION = 280;

  private RulesEvaluator() { }

  /**
   * Evalúa un intento.
   *
   * @param rubric dimensiones de la rúbrica con sus pesos, en orden
   * @param chat evidencia del intento
   * @param params parámetros ajustables por el docente
   * @return la nota, o el diferimiento si ninguna dimensión es medible
   */
  public static RulesOutcome evaluate(
      List<RubricWeight> rubric, ChatEvidence chat, RuleParams params) {
    boolean stuffed = StuffingGuard.isStuffed(chat);
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    Map<String, String> justifications = new LinkedHashMap<>();
    Map<String, List<EvidenceItem>> evidence = new LinkedHashMap<>();
    Map<String, BigDecimal> weights = new LinkedHashMap<>();
    List<String> excluded = new ArrayList<>();
    for (RubricWeight entry : rubric) {
      Optional<RuleDimension> dimension = RuleDimension.fromKey(entry.key());
      if (dimension.isEmpty()) {
        dimensions.put(entry.key(), 0);
        justifications.put(entry.key(), UNKNOWN_RUBRIC_TEXT);
        continue;
      }
      switch (dimension.get().measure(chat, params)) {
        case Measured measured -> {
          int score = stuffed ? Math.min(STUFFING_CAP, measured.score()) : measured.score();
          dimensions.put(entry.key(), score);
          weights.put(entry.key(), entry.weight());
          evidence.put(entry.key(), measured.checklist());
          justifications.put(entry.key(), justify(entry.key(), measured.checklist()));
        }
        case NotMeasurable ignored -> excluded.add(entry.key());
      }
    }
    Map<String, BigDecimal> scaled = WeightRedistribution.rescale(weights);
    if (scaled.isEmpty()) {
      return new RulesOutcome.Deferred("ninguna dimensión de la rúbrica es medible");
    }
    Map<String, Integer> measuredScores = new LinkedHashMap<>();
    scaled.keySet().forEach(key -> measuredScores.put(key, dimensions.get(key)));
    int overall = AttemptScore.of(measuredScores, scaled).overall();
    List<String> flags = stuffed ? List.of(FLAG_KEYWORD_STUFFING) : List.of();
    var notes = new RulesNotes(flags, excluded, RULES_VERSION);
    return new RulesOutcome.Scored(
        new RulesEvaluation(overall, dimensions, justifications, evidence, notes));
  }

  private static String justify(String key, List<EvidenceItem> checklist) {
    String detail =
        checklist.stream()
            .map(item -> item.signal() + ": " + item.detail())
            .collect(Collectors.joining("; "));
    String text = key + " — " + detail + ".";
    return text.length() <= MAX_JUSTIFICATION ? text : text.substring(0, MAX_JUSTIFICATION);
  }
}
