package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.AllocationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.AssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BulkAllocationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BulkAssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CourseBudgetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CourseBudgetResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditAssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditBulkAssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.MyBudgetResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.StudentBudgetListResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Bolsa de dinero de IA de un curso y su reparto entre los alumnos.
 * El ADMIN fija el total; el docente activo del curso lo reparte; el alumno
 * ve lo suyo. En la Fase 1 es solo informativo: no se corta el uso. */
@RestController
@RequestMapping("/api/llm")
public class CourseBudgetController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Permission and service scope for this operation. */
  private static final String BUDGET_READ = "llm.budget.read";


  /**
   * Authorization code of these routes.
   */
  private static final String AUTHZ_PERMISSION_LLM_BUDGET_WRITE = "llm.budget.write";
  /**
   * Nombre del curso en la ruta, tambien el del parametro de la consulta.
   */
  private static final String COURSE = "course_cohort_id";
  /**
   * Ruta de la bolsa de un curso para el docente.
   */
  private static final String BUDGET_PATH = "/courses/{course_cohort_id}/ai-budget";
  /**
   * Nombre del parametro que filtra los cursos sin IA.
   */
  private static final String INCLUDE_NON_AI = "include_non_ai";
  /**
   * Header de idempotencia del pedido.
   */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /**
   * Nombre del alumno en la ruta y en errores de validación.
   */
  private static final String STUDENT_ID = "student_id";

  /**
   * Bolsa y reparto.
   */
  private final CourseBudgetService service;
  /**
   * Exige ADMIN o el scope estandar del grupo, segun el endpoint.
   */
  private final GoldenSetAuthorization authorization;
  /**
   * Exige que el llamador sea el alumno que consulta lo suyo.
   */
  private final TutorGatewayAuthorization learnerAuthorization;
  /**
   * Exige docente activo del curso, contra courses-service.
   */
  private final CourseAuthorization courses;

  /** @param serviceParam bolsa y reparto
   * @param authorizationParam validacion del rol ADMIN y del scope
   * @param learnerAuthorizationParam validacion del alumno
   * @param coursesParam validacion del docente del curso */
  public CourseBudgetController(
      CourseBudgetService serviceParam,
      GoldenSetAuthorization authorizationParam,
      TutorGatewayAuthorization learnerAuthorizationParam,
      CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.learnerAuthorization = learnerAuthorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso-cohorte
   * @param body total en USD y motivo
   * @return la bolsa vigente; repetir el mismo total no agrega una version */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.budget-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {"llm.budget-admin.write", BACK_OFFICE_SCOPE})
  @PutMapping("/admin/courses/{course_cohort_id}/ai-budget")
  public CourseBudgetResponse fixTotal(
      @PathVariable(COURSE) String courseId, @RequestBody CourseBudgetRequest body) {
    CallerIdentity actor = authorization.requirePermittedConsumptionActor();
    courses.requireDelegatedPermission(uuid(COURSE, courseId), actor);
    return CourseBudgetResponse.from(
        service.fixTotal(uuid(COURSE, courseId), body.totalUsd(), body.reason(), actor));
  }

  /** @param courseId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return total, asignado, disponible y consumido del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping(BUDGET_PATH)
  public CourseBudgetResponse budget(
      @PathVariable(COURSE) String courseId,
      @RequestParam(name = INCLUDE_NON_AI, required = false) String includeNonAi) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseTeacher(course, actor);
    boolean nonAi = ConsumptionFilter.parseIncludeNonAi(includeNonAi);
    service.auditRead(course, actor, nonAi, false);
    return CourseBudgetResponse.from(service.budget(course, nonAi));
  }

  /** @param courseId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return los alumnos con dinero asignado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping(BUDGET_PATH + "/students")
  public StudentBudgetListResponse students(
      @PathVariable(COURSE) String courseId,
      @RequestParam(name = INCLUDE_NON_AI, required = false) String includeNonAi) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseTeacher(course, actor);
    boolean nonAi = ConsumptionFilter.parseIncludeNonAi(includeNonAi);
    service.auditRead(course, actor, nonAi, true);
    return StudentBudgetListResponse.of(course, nonAi, service.students(course, nonAi));
  }

  /** @param courseId curso-cohorte
   * @param studentId alumno que recibe el monto
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto total asignado y motivo opcional
   * @return lo del alumno y la bolsa resultante */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PutMapping(BUDGET_PATH + "/students/{student_id}")
  public AssignmentResponse assign(
      @PathVariable(COURSE) String courseId,
      @PathVariable(STUDENT_ID) String studentId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody AllocationRequest body) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseMutation(course, actor);
    var command =
        new AssignAllocation(
            course,
            List.of(uuid(STUDENT_ID, studentId)),
            body.allocatedUsd(),
            body.reason(),
            uuid(IDEMPOTENCY_KEY, idempotencyKey),
            actor);
    return AssignmentResponse.from(service.assign(command));
  }

  /**
   * Escritura aditiva en Créditos; comparte autorización y comando canónico.
   * @param courseId cohorte autorizada
   * @param studentId alumno destinatario
   * @param idempotencyKey clave de operación
   * @param body asignación absoluta en Créditos
   * @return resultado confirmado sin USD
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PutMapping(BUDGET_PATH + "/students/{student_id}/credit-allocation")
  public CreditAssignmentResponse assignCredits(
      @PathVariable(COURSE) String courseId,
      @PathVariable(STUDENT_ID) String studentId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CreditAllocationBody body) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseMutation(course, actor);
    var command = new AssignAllocation(course, List.of(uuid(STUDENT_ID, studentId)),
        CreditPresentationPolicy.usdForWholeCredits(body == null ? null : body.credits()),
        body == null ? null : body.reason(),
        uuid(IDEMPOTENCY_KEY, idempotencyKey), actor);
    return CreditAssignmentResponse.from(course, service.assign(command));
  }

  /** @param courseId curso-cohorte
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body alumnos, monto total asignado a cada uno y motivo opcional
   * @return lo de cada alumno y la bolsa resultante; todo o nada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping(BUDGET_PATH + "/students/bulk")
  public BulkAssignmentResponse assignBulk(
      @PathVariable(COURSE) String courseId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody BulkAllocationRequest body) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseMutation(course, actor);
    List<String> raw = body.studentIds() == null ? List.of() : body.studentIds();
    var command =
        new AssignAllocation(
            course,
            raw.stream().map(id -> uuid("student_ids", id)).toList(),
            body.allocatedUsd(),
            body.reason(),
            uuid(IDEMPOTENCY_KEY, idempotencyKey),
            actor);
    return BulkAssignmentResponse.from(service.assign(command));
  }

  /** Reparto atómico en Créditos, con las mismas restricciones del bulk USD.
   * @param courseId cohorte autorizada
   * @param idempotencyKey clave de operación
   * @param body alumnos e importe absoluto en Créditos
   * @return resultado confirmado sin USD */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping(BUDGET_PATH + "/students/bulk/credit-allocation")
  public CreditBulkAssignmentResponse assignBulkCredits(
      @PathVariable(COURSE) String courseId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CreditBulkAllocationBody body) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseMutation(course, actor);
    List<String> raw = body == null || body.studentIds() == null ? List.of() : body.studentIds();
    var command = new AssignAllocation(course, raw.stream().map(id -> uuid("student_ids", id)).toList(),
        CreditPresentationPolicy.usdForWholeCredits(body == null ? null : body.credits()),
        body == null ? null : body.reason(),
        uuid(IDEMPOTENCY_KEY, idempotencyKey), actor);
    return CreditBulkAssignmentResponse.from(course, service.assign(command));
  }

  /** @param courseId curso-cohorte
   * @return lo asignado y consumido por el propio alumno en ese curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.my-budget.read",
      legacyRoles = {STUDENT_ROLE},
      serviceScopes = {"llm.my-budget.read", "llm.tutor.interact"})
  @GetMapping("/me/ai-budget")
  public MyBudgetResponse mine(
      @RequestParam(name = COURSE, required = false) String courseId) {
    CallerIdentity learner = learnerAuthorization.require();
    UUID course = uuid(COURSE, courseId);
    return MyBudgetResponse.of(course, service.mine(course, learner));
  }

  private static UUID uuid(String name, String text) {
    try {
      return UUID.fromString(text == null ? "" : text.trim());
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          name, name + " es obligatorio y debe ser un UUID", exception);
    }
  }

  /** @param credits asignación absoluta positiva, múltiplo de diez
   * @param reason motivo opcional */
  public record CreditAllocationBody(String credits, @JsonProperty("reason") String reason) { }

  /** @param studentIds destinatarios
   * @param credits asignación absoluta positiva para cada uno
   * @param reason motivo opcional */
  public record CreditBulkAllocationBody(@JsonProperty("student_ids") List<String> studentIds,
      String credits, String reason) { }
}
