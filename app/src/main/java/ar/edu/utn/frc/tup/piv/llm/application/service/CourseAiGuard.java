package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Guarda de aplicación que decide si un curso/cohorte puede consumir IA.
 * Consulta {@link CourseAiModePort} en cada llamada; sin caché propia
 * (la de 60 s de {@code GatewayCourseAiEnabledClient} es suficiente).
 */
@Service
public class CourseAiGuard {

  /** Puerto de salida para consultar el modo de IA de la cohorte. */
  private final CourseAiModePort modes;

  /**
   * @param modesParam puerto hacia el dato de modo de IA por cohorte
   */
  public CourseAiGuard(CourseAiModePort modesParam) {
    this.modes = modesParam;
  }

  /** {@code true} solo con {@code AI_ENABLED}; con {@code null}, {@code UNKNOWN}
   * o una falla del puerto devuelve {@code false} sin lanzar.
   * @param courseCohortId identificador de la cohorte
   * @return true solo con {@code AI_ENABLED} */
  public boolean allows(UUID courseCohortId) {
    if (courseCohortId == null) {
      return false;
    }
    try {
      return modes.modeOf(courseCohortId).allowsAiSpend();
    } catch (RuntimeException e) {
      return false;
    }
  }

  /**
   * Verifica que la cohorte tenga IA habilitada y lanza si no la tiene.
   *
   * @param courseCohortId identificador de la cohorte a verificar
   * @param domain         dominio funcional de la llamada
   * @throws CourseAiDisabledException si {@link #allows(UUID)} devuelve false
   */
  public void requireAi(UUID courseCohortId, AiCallDomain domain) {
    if (!allows(courseCohortId)) {
      throw new CourseAiDisabledException(courseCohortId, domain);
    }
  }

  /** Corta si la atribución (o, sin curso, el alcance actual) es de un curso sin IA.
   * @param attribution atribución de la llamada; {@code null} usa el alcance actual */
  public void requireForCall(AiCallAttribution attribution) {
    AiCallAttribution effective =
        attribution != null && attribution.courseCohortId() != null
            ? attribution
            : AiCallScope.current();
    UUID course = effective.courseCohortId();
    if (course != null) {
      requireAi(course, effective.domain());
    }
  }
}
