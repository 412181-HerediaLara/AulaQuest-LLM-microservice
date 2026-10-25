package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Elige el motor de evaluación del intento según el modo de IA de su curso,
 * que informa Cursos. Sin IA confirmada no se evalúa; sin dato o ante un fallo
 * al consultarlo ({@code UNKNOWN}) el intento espera, nunca se descarta. */
@Component
public class EvaluationEngineSelector {
  /** Logger del aviso operativo cuando el modo no se pudo consultar. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationEngineSelector.class);

  /** Modo de IA del curso, fuente de Cursos. */
  private final CourseAiModePort modes;

  /** @param modesParam modo de IA del curso */
  public EvaluationEngineSelector(CourseAiModePort modesParam) {
    this.modes = modesParam;
  }

  /** @return un selector para quien no consulta a Cursos: todo curso es con IA */
  public static EvaluationEngineSelector modelOnly() {
    return new EvaluationEngineSelector(courseCohortId -> CourseAiMode.AI_ENABLED);
  }

  /** Elige el motor de una pasada. No la cuenta en {@code llm.evaluator.engine}:
   * la cuenta quien actúa con él, así un duplicado descartado no suma.
   * @param courseCohortId curso/cohorte del intento
   * @return {@code MODEL} con IA, {@code NONE} sin IA y {@code RULES} sin dato */
  public EvaluationEngine engineFor(UUID courseCohortId) {
    return EvaluationEngine.forCourse(modeOf(courseCohortId));
  }

  /** Modo que informa Cursos, para revisar lo estacionado.
   * @param courseCohortId curso/cohorte con intentos estacionados
   * @return el modo, o {@code UNKNOWN} sin dato o con Cursos caído */
  public CourseAiMode courseMode(UUID courseCohortId) {
    return modeOf(courseCohortId);
  }

  private CourseAiMode modeOf(UUID courseCohortId) {
    try {
      CourseAiMode mode = modes.modeOf(courseCohortId);
      return mode == null ? CourseAiMode.UNKNOWN : mode;
    } catch (RuntimeException failure) {
      LOG.warn(
          "No se pudo consultar el modo de IA del curso {}; el intento espera [tipo={}]",
          courseCohortId,
          failure.getClass().getSimpleName());
      return CourseAiMode.UNKNOWN;
    }
  }
}
