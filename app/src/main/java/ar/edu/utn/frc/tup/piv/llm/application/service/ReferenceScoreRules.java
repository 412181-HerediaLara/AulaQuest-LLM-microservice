package ar.edu.utn.frc.tup.piv.llm.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reglas de los puntajes de referencia que comparten los golden sets de curso
 * y el institucional. */
final class ReferenceScoreRules {
  /** Puntaje máximo aceptado para una dimensión de referencia. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Campo que se informa cuando falla el conjunto de puntajes. */
  private static final String SCORES_FIELD = "referenceScores";
  /** Las cinco dimensiones institucionales. */
  private static final Set<String> INSTITUTIONAL =
      Set.of("AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY");

  private ReferenceScoreRules() { }

  /** Enteros de 0 a 100 y, si usa solo claves institucionales, las cinco; un
   * caso que trae todas las claves del pack de su golden set se puntúa sobre
   * ellas, aunque sean solo algunas de las institucionales.
   * @param scores puntajes de referencia del caso
   * @param packKeys claves del pack de la versión, vacías si no tiene pack */
  static void validate(JsonNode scores, List<String> packKeys) {
    if (scores == null || !scores.isObject() || scores.isEmpty()) {
      throw new CourseGoldenSetService.InvalidReferenceScoresException(SCORES_FIELD);
    }
    var keys = new HashSet<String>();
    var fields = scores.fields();
    while (fields.hasNext()) {
      var field = fields.next();
      keys.add(field.getKey());
      if (field.getKey().isBlank()
          || !field.getValue().canConvertToInt()
          || field.getValue().asInt() < 0
          || field.getValue().asInt() > MAX_REFERENCE_SCORE) {
        throw new CourseGoldenSetService.InvalidReferenceScoresException(field.getKey());
      }
    }
    boolean scoredOnPack = packKeys != null && !packKeys.isEmpty() && keys.containsAll(packKeys);
    if (!scoredOnPack && INSTITUTIONAL.containsAll(keys) && !keys.containsAll(INSTITUTIONAL)) {
      throw new CourseGoldenSetService.InvalidReferenceScoresException(SCORES_FIELD);
    }
  }
}
