package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Elige el motor de evaluación del intento según el modo de IA de su curso,
 * que informa Cursos. Sin dato o ante un fallo al consultarlo se evalúa con
 * modelo, como antes: el evaluador trata {@code UNKNOWN} como con IA. */
@Component
public class EvaluationEngineSelector {
  /** Logger del aviso operativo cuando el modo no se pudo consultar. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationEngineSelector.class);

  /** Modo de IA del curso, fuente de Cursos. */
  private final CourseAiModePort modes;
  /** Métricas del evaluador, con el modo y el motor elegidos. */
  private final EvaluationMetrics metrics;

  /** @param modesParam modo de IA del curso
   * @param metricsParam métricas del evaluador */
  public EvaluationEngineSelector(CourseAiModePort modesParam, EvaluationMetrics metricsParam) {
    this.modes = modesParam;
    this.metrics = metricsParam;
  }

  /** @return un selector para quien no consulta a Cursos: todo curso es con IA */
  public static EvaluationEngineSelector modelOnly() {
    return new EvaluationEngineSelector(
        courseCohortId -> CourseAiMode.AI_ENABLED, new EvaluationMetrics(null));
  }

  /** Elige el motor de una pasada de evaluación y la cuenta en
   * {@code llm.evaluator.engine}: cada evaluación y cada reintento suman uno.
   * @param courseCohortId curso/cohorte del intento
   * @return {@code RULES} si Cursos informa el curso sin IA; si no, {@code MODEL} */
  public EvaluationEngine engineFor(UUID courseCohortId) {
    CourseAiMode mode = modeOf(courseCohortId);
    EvaluationEngine engine = EvaluationEngine.forCourse(mode);
    metrics.recordEngine(mode, engine);
    return engine;
  }

  /** Si Cursos informa el curso con IA de forma explícita. Sin contarlo en la
   * métrica, y sin dato es falso: una falla de Cursos no despierta lo que
   * espera al motor de reglas.
   * @param courseCohortId curso/cohorte con intentos estacionados
   * @return {@code true} solo con {@code AI_ENABLED} */
  public boolean aiEnabled(UUID courseCohortId) {
    return modeOf(courseCohortId) == CourseAiMode.AI_ENABLED;
  }

  private CourseAiMode modeOf(UUID courseCohortId) {
    try {
      CourseAiMode mode = modes.modeOf(courseCohortId);
      return mode == null ? CourseAiMode.UNKNOWN : mode;
    } catch (RuntimeException failure) {
      LOG.warn(
          "No se pudo consultar el modo de IA del curso {}; se evalúa con modelo [tipo={}]",
          courseCohortId,
          failure.getClass().getSimpleName());
      return CourseAiMode.UNKNOWN;
    }
  }
}
