package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseOrganizationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ModeLevelItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ModeResponse;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Modo de la key del alumno de un curso, para el servicio Practical (M2M):
 * decide si el IDE ofrece la key propia. Mismo guard que los pasos del asistente. */
@RestController
@RequestMapping("${app.api.private-path}/assistant/student-key-mode")
public class StudentKeyModeController {
  /** Scope del servicio que llama. */
  private static final String SCOPE = "llm.assistant.step";
  /** Permiso de la ruta en el catálogo (el servicio llega por el scope). */
  private static final String PERMISSION = "llm.conversation.read";

  /** Casos de uso de la política. */
  private final CourseStudentKeyPolicyService service;
  /** Frontera de organización del curso. */
  private final CourseOrganizationAuthorization organizations;

  /** @param serviceParam casos de uso de la política
   * @param organizationsParam frontera de organización del curso */
  public StudentKeyModeController(CourseStudentKeyPolicyService serviceParam,
      CourseOrganizationAuthorization organizationsParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
  }

  /** @param courseId curso consultado; de otra organización responde 404
   * @return el modo que rige (SYSTEM_ONLY sin política o si ningún nivel
   *     admite la key del alumno), el configurado y los niveles */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = PERMISSION,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SCOPE})
  @PreAuthorize("hasRole('MS') and hasAuthority('" + SCOPE + "')")
  @GetMapping
  public ModeResponse mode(@RequestParam("course_id") UUID courseId) {
    organizations.requireOrganization(courseId);
    var levels = service.levels(courseId).stream().map(level -> new ModeLevelItem(level.assistance(),
        level.function(), level.byokApplicable(), level.byokApplicable() ? null : level.reason())).toList();
    return new ModeResponse(courseId, service.effectivePracticeMode(courseId), service.practiceMode(courseId), levels);
  }
}
