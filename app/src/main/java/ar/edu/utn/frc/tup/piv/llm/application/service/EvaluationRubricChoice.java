package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Elige la rúbrica de un intento: la calibrada del desafío o del curso y, si
 * no hay, la institucional configurada. Nunca deja un intento sin rúbrica. */
final class EvaluationRubricChoice {
  /** Logger del origen de la rúbrica de cada intento. */
  private final Logger log;

  EvaluationRubricChoice() {
    this.log = LoggerFactory.getLogger(EvaluationRubricChoice.class);
  }

  /** @param attempt intento a evaluar
   * @param calibrated rúbrica de la calibración vigente
   * @param institutional rúbrica institucional configurada
   * @return la rúbrica elegida y si sale de la calibración vigente */
  Choice choose(AttemptEvaluationService.ClosedAttempt attempt, CalibratedRubricPort calibrated,
      UUID institutional) {
    var found = calibrated.rubricVersionOf(attempt.challengeId(), attempt.courseCohortId());
    if (found.isEmpty()) {
      log.info("Intento {} sin calibración vigente: rúbrica institucional {} [curso={}]",
          attempt.attemptId(), institutional, attempt.courseCohortId());
      return new Choice(institutional, false);
    }
    UUID version = found.get();
    log.info("Intento {} con la rúbrica calibrada {} [curso={}]",
        attempt.attemptId(), version, attempt.courseCohortId());
    return new Choice(version, true);
  }

  /** Las instrucciones docentes solo entran si la rúbrica es la calibrada y
   * esa corrida se calibró con ellas; si no, se corrige como antes.
   * @param attempt intento a evaluar
   * @param calibrated calibración vigente
   * @param choice rúbrica elegida para el intento
   * @return si el prompt del docente va en la corrección */
  boolean usesTeacherPrompt(AttemptEvaluationService.ClosedAttempt attempt,
      CalibratedRubricPort calibrated, Choice choice) {
    return choice.calibrated()
        && calibrated.usesTeacherPrompt(attempt.challengeId(), attempt.courseCohortId());
  }

  /** Las instrucciones docentes de la rúbrica elegida, o vacío.
   * @param attempt intento a evaluar
   * @param calibrated calibración vigente
   * @param choice rúbrica elegida para el intento
   * @param prompts lector de las instrucciones docentes
   * @return las instrucciones docentes, o cadena vacía */
  String teacherPrompt(AttemptEvaluationService.ClosedAttempt attempt,
      CalibratedRubricPort calibrated, Choice choice, EvaluatorTeacherPrompt prompts) {
    return usesTeacherPrompt(attempt, calibrated, choice) ? prompts.of(choice.version()) : "";
  }

  /** @param version versión de rúbrica con la que evaluar
   * @param calibrated si sale de la calibración vigente (no es la
   *     institucional) */
  record Choice(UUID version, boolean calibrated) { }

  /** @param values explicaciones por clave
   * @param rubric rúbrica publicada
   * @return explicaciones en el orden de sus dimensiones */
  static Map<String, String> orderedJustifications(Map<String, String> values, EffectiveRubric rubric) {
    Map<String, String> ordered = new LinkedHashMap<>();
    for (var dimension : rubric.dimensions()) {
      ordered.put(dimension.key(), values.get(dimension.key()));
    }
    return ordered;
  }
}
