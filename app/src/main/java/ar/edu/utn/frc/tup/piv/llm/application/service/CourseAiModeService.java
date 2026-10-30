package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Traduce {@code ai_enabled} y {@code calibration_status} de la cohorte
 * al modo de los selectores. Sin dato o ante una falla resuelve
 * {@code UNKNOWN}: no habilita gasto. Cuando {@code requireApprovedCalibration}
 * está activo, el modo efectivo {@code AI_ENABLED} exige intención del docente
 * y calibración aprobada. */
@Service
public class CourseAiModeService implements CourseAiModePort {

  /** Fuente del dato {@code ai_enabled} (Courses, por Gateway). */
  private final CourseAiEnabledPort courseAiEnabled;

  /** Flag para exigir calibración aprobada para considerar IA activa. */
  private final boolean requireApprovedCalibration;

  /** @param courseAiEnabledParam fuente del indicador de IA de la cohorte */
  public CourseAiModeService(CourseAiEnabledPort courseAiEnabledParam) {
    this(courseAiEnabledParam, false);
  }

  /** @param courseAiEnabledParam fuente del indicador de IA de la cohorte
   * @param requireApprovedCalibrationParam si exige calibración aprobada
   *     para considerar IA efectiva */
  @Autowired
  public CourseAiModeService(
      CourseAiEnabledPort courseAiEnabledParam,
      @Value("${llm.courses.require-approved-calibration:false}") boolean requireApprovedCalibrationParam) {
    this.courseAiEnabled = courseAiEnabledParam;
    this.requireApprovedCalibration = requireApprovedCalibrationParam;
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
      if (!requireApprovedCalibration) {
        return CourseAiMode.fromEnabled(Optional.of(status.get().aiEnabled()));
      }
      return CourseAiMode.fromCohortState(
          Optional.of(status.get().aiEnabled()),
          status.get().calibrationStatus());
    } catch (RuntimeException exception) {
      return CourseAiMode.UNKNOWN;
    }
  }
}
