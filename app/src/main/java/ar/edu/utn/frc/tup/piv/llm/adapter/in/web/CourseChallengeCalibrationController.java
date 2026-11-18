package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CourseChallengeCalibrationsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseChallengeCalibrationService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Sección "Desafíos del curso" del panel: cómo se califica cada uno. */
@RestController
public class CourseChallengeCalibrationController {
  /** Lectura de la calibración de cada desafío. */
  private final CourseChallengeCalibrationService challenges;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization identity;
  /** Docente activo del curso. */
  private final CourseAuthorization courses;

  /** @param challengesParam lectura de la calibración de cada desafío
   * @param identityParam identidad del llamador
   * @param coursesParam docente activo del curso */
  public CourseChallengeCalibrationController(CourseChallengeCalibrationService challengesParam,
      GoldenSetAuthorization identityParam, CourseAuthorization coursesParam) {
    this.challenges = challengesParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return cada desafío del curso con la calibración que lo rige */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/calibration/challenges")
  public CourseChallengeCalibrationsResponse list(@PathVariable UUID courseId) {
    var actor = identity.requirePermittedUser();
    courses.requireCourseTeacher(courseId, actor);
    return CourseChallengeCalibrationsResponse.of(challenges.list(courseId, actor));
  }
}
