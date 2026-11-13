package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.KeyReportResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ModelRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.PolicyRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.PolicyResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ProviderImpactResponse;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.Change;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Política del curso para la key propia del alumno: la configura el docente o
 * el administrador del curso, que también ve cuántos alumnos ya la cargaron.
 * El curso es de la organización del pedido; otro responde el mismo 404. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseStudentKeyPolicyController {
  /** Permiso de todas las rutas del docente: ver y cambiar la política. */
  private static final String MANAGE = "llm.student-key-policy.manage";

  /** Casos de uso de la política. */
  private final CourseStudentKeyPolicyService service;
  /** Docente activo del curso. */
  private final CourseAuthorization courses;
  /** ADMIN o servicio delegante. */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam casos de uso de la política
   * @param coursesParam autorización de docente del curso
   * @param authorizationParam autorización base */
  public CourseStudentKeyPolicyController(CourseStudentKeyPolicyService serviceParam,
      CourseAuthorization coursesParam, GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.courses = coursesParam;
    this.authorization = authorizationParam;
  }

  /** @param courseId curso
   * @return la política y los modelos que el curso puede fijar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/student-key-policy")
  public PolicyResponse get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return PolicyResponse.from(service.view(courseId));
  }

  /** @param courseId curso
   * @param request modo de práctica y modelos del sistema a fijar
   * @return la política guardada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/student-key-policy")
  public PolicyResponse put(@PathVariable UUID courseId, @RequestBody PolicyRequest request) {
    GatewayUserSupport.requireHumanAccount();
    CallerIdentity actor = courses.requireCourseEditor(courseId, authorization::require);
    List<ModelRequest> models = request.models() == null ? List.of() : request.models();
    var change = new Change(request.practiceMode(), request.assessmentMode(),
        models.stream().map(ModelRequest::toChoice).toList());
    return PolicyResponse.from(service.replace(courseId, change, requireUser(actor)));
  }

  /** @param courseId curso; vuelve a usar solo la key del sistema */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/student-key-policy")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseEditor(courseId, authorization::require);
    service.remove(courseId);
  }

  /** @param courseId curso
   * @param studentIds alumnos separados por coma, hasta 500
   * @return quiénes ya cargaron su key y quiénes no, sin mostrar ninguna key */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/student-keys")
  public KeyReportResponse studentKeys(@PathVariable UUID courseId,
      @RequestParam(name = "student_ids", defaultValue = "") String studentIds) {
    GatewayUserSupport.requireHumanAccount();
    CallerIdentity actor = courses.requireCourseManager(courseId, authorization::require);
    return KeyReportResponse.from(courseId, service.report(courseId, parse(studentIds), actor));
  }

  /** @param courseId curso
   * @param provider proveedor que el docente piensa quitar de la política
   * @return cuántos alumnos del padrón lo tienen como principal y como
   *     respaldo, sin quiénes */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = MANAGE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/student-key-policy/provider-impact")
  public ProviderImpactResponse providerImpact(@PathVariable UUID courseId, @RequestParam String provider) {
    GatewayUserSupport.requireHumanAccount();
    CallerIdentity actor = courses.requireCourseManager(courseId, authorization::require);
    var impact = service.providerImpact(courseId, provider, actor);
    return new ProviderImpactResponse(courseId, provider, impact.primary(), impact.backup());
  }

  private static UUID requireUser(CallerIdentity actor) {
    if (actor.delegatedUserId() == null) {
      throw LlmErrorCode.FORBIDDEN.exception("Requiere un usuario");
    }
    return actor.delegatedUserId();
  }

  private static List<UUID> parse(String studentIds) {
    try {
      return Arrays.stream(studentIds.split(",")).map(String::trim).filter(value -> !value.isEmpty())
          .map(UUID::fromString).distinct().toList();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable("student_ids debe ser una lista de ids separados por coma.", "student_ids",
          CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of(), invalid);
    }
  }
}
