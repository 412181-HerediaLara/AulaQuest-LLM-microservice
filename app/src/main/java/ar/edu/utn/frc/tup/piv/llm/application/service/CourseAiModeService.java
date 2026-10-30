package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Traduce {@code ai_enabled} y {@code calibration_status} de la cohorte
 * al modo de los selectores. Sin dato o ante una falla resuelve
 * {@code UNKNOWN}: no habilita gasto. El modo efectivo {@code AI_ENABLED}
 * exige intención del docente y calibración aprobada. */
@Service
public class CourseAiModeService implements CourseAiModePort {

  /** Fuente del dato {@code ai_enabled} (Courses, por Gateway). */
  private final CourseAiEnabledPort courseAiEnabled;

  /** @param courseAiEnabledParam fuente del indicador de IA de la cohorte */
  public CourseAiModeService(CourseAiEnabledPort courseAiEnabledParam) {
    this.courseAiEnabled = courseAiEnabledParam;
  }

  /** {@inheritDoc} */
  @Override
  public CourseAiMode modeOf(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CourseAiMode.UNKNOWN;
    }
    try {
      Optional<CourseAiEnabledPort.CourseAiStatus> status = courseAiEnabled.findStatus(courseCohortId);
      if (status == null || status.isEmpty()) {
        return CourseAiMode.UNKNOWN;
      }
      return CourseAiMode.fromCohortState(
          Optional.of(status.get().aiEnabled()),
          status.get().calibrationStatus());
    } catch (RuntimeException exception) {
      return CourseAiMode.UNKNOWN;
    }
  }
}
