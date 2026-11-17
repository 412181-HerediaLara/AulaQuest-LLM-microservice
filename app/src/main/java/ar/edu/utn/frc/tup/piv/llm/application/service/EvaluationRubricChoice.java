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
   * @param calibrated calibración vigente
   * @param institutional rúbrica institucional configurada
   * @return la rúbrica elegida, si sale de la calibración vigente y de qué corrida */
  Choice choose(AttemptEvaluationService.ClosedAttempt attempt, CalibratedRubricPort calibrated,
      UUID institutional) {
    var found = calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId());
    if (found.isEmpty()) {
      log.info("Intento {} sin calibración vigente: rúbrica institucional {} [curso={}]",
          attempt.attemptId(), institutional, attempt.courseCohortId());
      return new Choice(institutional, null, false);
    }
    var governing = found.get();
    log.info("Intento {} con la rúbrica calibrada {} de la corrida {} [curso={}]",
        attempt.attemptId(), governing.rubricVersionId(), governing.calibrationRunId(),
        attempt.courseCohortId());
    return new Choice(governing.rubricVersionId(), governing.calibrationRunId(),
        governing.teacherPrompt());
  }

  /** Las instrucciones docentes solo entran si la rúbrica es la calibrada y
   * esa corrida se calibró con ellas; si no, se corrige como antes. Sale de la
   * misma corrida que la rúbrica, sin otra consulta.
   * @param choice rúbrica elegida para el intento
   * @return si el prompt del docente va en la corrección */
  boolean usesTeacherPrompt(Choice choice) {
    return choice.calibrated() && choice.teacherPrompt();
  }

  /** Las instrucciones docentes de la rúbrica elegida, o vacío.
   * @param choice rúbrica elegida para el intento
   * @param prompts lector de las instrucciones docentes
   * @return las instrucciones docentes, o cadena vacía */
  String teacherPrompt(Choice choice, EvaluatorTeacherPrompt prompts) {
    return usesTeacherPrompt(choice) ? prompts.of(choice.version()) : "";
  }

  /** @param version versión de rúbrica con la que evaluar
   * @param runId corrida de calibración de la que sale; null si es la
   *     institucional
   * @param teacherPrompt si esa corrida se calibró con las instrucciones
   *     docentes */
  record Choice(UUID version, UUID runId, boolean teacherPrompt) {
    /** @return si sale de la calibración vigente (no es la institucional) */
    boolean calibrated() {
      return runId != null;
    }
  }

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
