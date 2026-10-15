package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Guardas de verificación de calibración para flujos humanos (docente/admin). */
@Component
public final class CalibrationVerificationAuthorization {
  /** Course role authorization. */
  private final CourseAuthorization courses;

  /** @param coursesParam course role authorization */
  public CalibrationVerificationAuthorization(CourseAuthorization coursesParam) {
    this.courses = coursesParam;
  }

  /** Flujo humano docente: usuario con rol docente o ADMIN.
   * @return actor humano resuelto. */
  public CallerIdentity requireHuman() {
    return HumanPrincipalSupport.requireUserWithRole(
        "GESTOR", "PROFESSOR", "PROFESSOR_READ_ONLY", "TEACHER", "DOCENTE", "ADMIN");
  }

  /** Flujo humano admin: usuario con rol ADMIN.
   * @return actor humano resuelto. */
  public CallerIdentity requireHumanAdmin() {
    return HumanPrincipalSupport.requireUserWithRole("ADMIN");
  }

  /** Requires the caller to teach the requested course (flujo humano).
   * @param courseId course cohort identifier
   * @return authenticated human caller */
  public CallerIdentity requireCourseTeacher(UUID courseId) {
    CallerIdentity caller = requireHuman();
    courses.requireCourseTeacher(courseId, caller);
    return caller;
  }

  /** Requires the caller to have mutation permissions on the requested course.
   * @param courseId course cohort identifier
   * @return authenticated human caller */
  public CallerIdentity requireCourseMutation(UUID courseId) {
    CallerIdentity caller = requireHuman();
    courses.requireCourseMutation(courseId, caller);
    return caller;
  }
}
