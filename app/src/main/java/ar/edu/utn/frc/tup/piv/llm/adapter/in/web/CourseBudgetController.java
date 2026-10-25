package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.AllocationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.AssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BulkAllocationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BulkAssignmentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CourseBudgetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CourseBudgetResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.MyBudgetResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.StudentBudgetListResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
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
  /** Nombre del curso en la ruta, tambien el del parametro de la consulta. */
  private static final String COURSE = "course_cohort_id";
  /** Ruta de la bolsa de un curso para el docente. */
  private static final String BUDGET_PATH = "/courses/{course_cohort_id}/ai-budget";
  /** Nombre del parametro que filtra los cursos sin IA. */
  private static final String INCLUDE_NON_AI = "include_non_ai";
  /** Header de idempotencia del pedido. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /** Bolsa y reparto. */
  private final CourseBudgetService service;
  /** Exige ADMIN o el scope estandar del grupo, segun el endpoint. */
  private final GoldenSetAuthorization authorization;
  /** Exige que el llamador sea el alumno que consulta lo suyo. */
  private final TutorGatewayAuthorization learnerAuthorization;
  /** Exige docente activo del curso, contra courses-service. */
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
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.write")
  @PutMapping("/admin/courses/{course_cohort_id}/ai-budget")
  public CourseBudgetResponse fixTotal(
      @PathVariable(COURSE) String courseId, @RequestBody CourseBudgetRequest body) {
    CallerIdentity actor = authorization.requireConsumptionAdmin();
    return CourseBudgetResponse.from(
        service.fixTotal(uuid(COURSE, courseId), body.totalUsd(), body.reason(), actor));
  }

  /** @param courseId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return total, asignado, disponible y consumido del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.read")
  @GetMapping(BUDGET_PATH)
  public CourseBudgetResponse budget(
      @PathVariable(COURSE) String courseId,
      @RequestParam(name = INCLUDE_NON_AI, required = false) String includeNonAi) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requireHumanTeacherOrService();
    courses.requireCourseTeacher(course, actor);
    boolean nonAi = ConsumptionFilter.parseIncludeNonAi(includeNonAi);
    service.auditRead(course, actor, nonAi, false);
    return CourseBudgetResponse.from(service.budget(course, nonAi));
  }

  /** @param courseId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return los alumnos con dinero asignado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.read")
  @GetMapping(BUDGET_PATH + "/students")
  public StudentBudgetListResponse students(
      @PathVariable(COURSE) String courseId,
      @RequestParam(name = INCLUDE_NON_AI, required = false) String includeNonAi) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requireHumanTeacherOrService();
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
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.write")
  @PutMapping(BUDGET_PATH + "/students/{student_id}")
  public AssignmentResponse assign(
      @PathVariable(COURSE) String courseId,
      @PathVariable("student_id") String studentId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody AllocationRequest body) {
    UUID course = uuid(COURSE, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseMutation(course, actor);
    var command =
        new AssignAllocation(
            course,
            List.of(uuid("student_id", studentId)),
            body.allocatedUsd(),
            body.reason(),
            uuid(IDEMPOTENCY_KEY, idempotencyKey),
            actor);
    return AssignmentResponse.from(service.assign(command));
  }

  /** @param courseId curso-cohorte
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body alumnos, monto total asignado a cada uno y motivo opcional
   * @return lo de cada alumno y la bolsa resultante; todo o nada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.write")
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

  /** @param courseId curso-cohorte
   * @return lo asignado y consumido por el propio alumno en ese curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.budget.read")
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
}
