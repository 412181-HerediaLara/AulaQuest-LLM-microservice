package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Usar en este curso" (HU 10109), deprecado el 2026-10-21: asignaba una key
 * personal a las funciones del curso, que ahora usan siempre la key del
 * sistema. La key personal se activa en {@code
 * /courses/{courseId}/personal-keys}, solo para el generador y el tutor. Se
 * conserva la ruta para que un cliente viejo reciba un error explicado y no un
 * 404.
 */
@RestController
public class CourseAiSetupController {
  /**
   * Lo que recibe el cliente viejo.
   */
  static final String DEPRECATED = "El paso Ãºnico ya no existe: las funciones del curso usan la IA de la plataforma"
      + " y tu key personal se activa en \"Tu key en este curso\"";

  /**
   * AutorizaciÃ³n base.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Docente activo del curso.
   */
  private final CourseAuthorization courses;

  /** @param authorizationParam autorizaciÃ³n base
   * @param coursesParam autorizaciÃ³n de docente del curso */
  public CourseAiSetupController(GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     siempre (422), despuÃ©s de autorizar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @Deprecated(since = "4.7.0")
  @PostMapping("${app.api.private-path}/courses/{courseId}/ai-setup")
  public void apply(@PathVariable UUID courseId) {
    authorization.requirePermittedAccount();
    courses.requireCourseManager(courseId, authorization::require);
    throw LlmErrorCode.LLM_AI_SETUP_DEPRECATED.exception(DEPRECATED);
  }
}
