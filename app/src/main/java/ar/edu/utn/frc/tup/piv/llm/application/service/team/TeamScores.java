package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pasa las evaluaciones del equipo (claves de dimensión en minúscula, como las
 * pide el prompt) a las claves de la rúbrica, que usan los pesos y la nota. */
final class TeamScores {
  private TeamScores() { }

  /** @param key clave de dimensión
   * @return la clave como la usan las evaluaciones del equipo */
  static String lower(String key) {
    return key.toLowerCase(Locale.ROOT);
  }

  /** @param rubric prompt con las claves y los pesos de la rúbrica
   * @param evaluation evaluación de un miembro
   * @return su puntaje por dimensión, con las claves de la rúbrica */
  static Map<String, Integer> byRubricKey(EvaluatorPrompt.Rendered rubric, TeamEvaluation evaluation) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (String key : rubric.keys()) {
      scores.put(key, evaluation.verdicts().get(lower(key)).score());
    }
    return scores;
  }

  /** De cada dimensión toma el veredicto de A más cercano a la mediana (el primero
   * si empatan): sus nivel y cita son los de A al comparar con B.
   * @param rubric prompt con las claves de la rúbrica
   * @param medians mediana de A por dimensión, con las claves de la rúbrica
   * @param evaluations evaluaciones válidas de A, en el orden de las llamadas
   * @return una evaluación con el veredicto representativo de A por dimensión */
  static TeamEvaluation representative(EvaluatorPrompt.Rendered rubric, Map<String, Integer> medians,
      List<TeamEvaluation> evaluations) {
    Map<String, DimensionVerdict> chosen = new LinkedHashMap<>();
    for (String key : rubric.keys()) {
      int median = medians.get(key);
      DimensionVerdict closest = null;
      for (TeamEvaluation evaluation : evaluations) {
        DimensionVerdict candidate = evaluation.verdicts().get(lower(key));
        if (closest == null || Math.abs(candidate.score() - median) < Math.abs(closest.score() - median)) {
          closest = candidate;
        }
      }
      chosen.put(lower(key), closest);
    }
    return new TeamEvaluation(chosen);
  }
}
