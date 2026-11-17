package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.PracticalGraderModelsController.ModelsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PracticalGraderModelsService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The teacher of a course reads the models its organization admits for practical grading, so the
 * key they activate can be one of them. Same access as reading the personal keys of the course. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/practical-grader-models")
public class CoursePracticalGraderModelsController {
  /** Use cases of the list. */
  private final PracticalGraderModelsService service;
  /** Service authorization rule, as the personal keys of the course use it. */
  private final GoldenSetAuthorization authorization;
  /** Teacher of the course. */
  private final CourseAuthorization courses;

  /** @param serviceParam use cases of the list
   * @param authorizationParam service authorization rule
   * @param coursesParam teacher of the course */
  public CoursePracticalGraderModelsController(PracticalGraderModelsService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId course
   * @return the models admitted for practical grading by the organization that owns the course; empty
   *     admits any chat model */
  @RequirePermission(value = "llm.personal-key.read",
      legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public ModelsResponse list(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return ModelsResponse.from(service.list());
  }
}
