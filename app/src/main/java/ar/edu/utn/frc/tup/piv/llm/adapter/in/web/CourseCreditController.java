package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CourseCreditResponseMapper;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CourseCreditResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OrganizationAdministration;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseCreditReadService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lecturas docentes por cohorte, sin abrir rutas ADMIN. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{course_cohort_id}/ai-consumption/credits")
public class CourseCreditController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_BUDGET_READ = "llm.budget.read";
  /** Nombre contractual de la cohorte. */
  private static final String COHORT = "course_cohort_id";
  /** Nombre contractual del alumno. */
  private static final String LEARNER_PARAMETER = "student_id";
  /** Identidad confiable. */
  private final GoldenSetAuthorization identities;
  /** Pertenencia y lectura de la cohorte. */
  private final CourseAuthorization courses;
  /** Proyecciones auditadas. */
  private final CourseCreditReadService service;
  /** Conversión común y DTO docente. */
  private final CourseCreditResponseMapper mapper;
  /** Períodos UTC. */
  private final Clock clock;
  /** Organization administration, decided by permission. */
  private final OrganizationAdministration administration;

  /** @param identitiesParam identidad
   * @param coursesParam autoridad de cohorte
   * @param serviceParam consultas
   * @param mapperParam proyección
   * @param clockParam reloj
   * @param administrationParam administración de la organización, por permiso */
  public CourseCreditController(GoldenSetAuthorization identitiesParam, CourseAuthorization coursesParam,
      CourseCreditReadService serviceParam, CourseCreditResponseMapper mapperParam, Clock clockParam,
      OrganizationAdministration administrationParam) {
    identities = identitiesParam;
    courses = coursesParam;
    service = serviceParam;
    mapper = mapperParam;
    clock = clockParam;
    administration = administrationParam;
  }

  /** @param course cohorte de ruta
   * @param parameters período y agrupación
   * @return saldos agregados y actividad por dominio/período */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public CourseCreditResponses.CourseSummary summary(@PathVariable(COHORT) String course,
      @RequestParam Map<String, String> parameters) {
    var scope = scope(course, parameters, null, false);
    return mapper.summary(service.summary(scope.query(), scope.actor()), scope.query());
  }

  /** @param course cohorte de ruta
   * @param parameters período y paginación
   * @return alumnos registrados confirmados por Courses */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/students")
  public CourseCreditResponses.Students students(@PathVariable(COHORT) String course,
      @RequestParam Map<String, String> parameters) {
    var scope = scope(course, parameters, null, false);
    return mapper.students(service.students(scope.query(), scope.actor()), scope.query());
  }

  /** @param course cohorte de ruta
   * @param parameters período, búsqueda, orden y página
   * @return padrón paginado con los registros de alumnos activos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/roster")
  public CourseCreditResponses.RosterPage roster(@PathVariable(COHORT) String course,
      @RequestParam Map<String, String> parameters) {
    UUID cohort = cohortId(course);
    CallerIdentity actor = courseManager(cohort);
    var request = new CreditRequestParameters(parameters);
    var query = request.roster(cohort, clock);
    var page = request.rosterPage();
    return mapper.roster(service.rosterPage(query, page, actor), query, page);
  }

  /** @param course cohorte de ruta
   * @param student alumno cuya pertenencia se verifica
   * @param parameters período y agrupación
   * @return cuenta individual con costo físico separado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/students/{student_id}")
  public CourseCreditResponses.Student student(@PathVariable(COHORT) String course,
      @PathVariable(LEARNER_PARAMETER) String student, @RequestParam Map<String, String> parameters) {
    var scope = scope(course, parameters, student, false);
    return mapper.student(service.student(scope.query(), scope.actor()), scope.query());
  }

  /** @param course cohorte de ruta
   * @param parameters alumno opcional, vista y cursor
   * @return asientos o reservas sin payloads administrativos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/history")
  public CourseCreditResponses.History history(@PathVariable(COHORT) String course,
      @RequestParam Map<String, String> parameters) {
    var scope = scope(course, parameters, null, true);
    return CourseCreditResponseMapper.history(service.history(scope.query(), scope.actor()), scope.query());
  }

  private Authorized scope(String course, Map<String, String> parameters, String student, boolean history) {
    UUID cohort = cohortId(course);
    CallerIdentity actor = courseManager(cohort);
    var request = new CreditRequestParameters(parameters);
    UUID learner = student == null ? history ? request.optionalUuid(LEARNER_PARAMETER) : null
        : new CreditRequestParameters(Map.of(LEARNER_PARAMETER, student)).requiredUuid(LEARNER_PARAMETER);
    return new Authorized(request.course(cohort, learner, history, clock), actor);
  }

  private static UUID cohortId(String course) {
    return new CreditRequestParameters(Map.of(COHORT, course)).requiredUuid(COHORT);
  }

  private CallerIdentity courseManager(UUID cohort) {
    return administration.holds() ? identities.requirePermittedConsumptionActor()
        : courses.requireCourseManager(cohort, identities::require);
  }

  /** @param query alcance ya autorizado
   * @param actor autoridad confiable */
  private record Authorized(CourseCreditQuery query, CallerIdentity actor) { }
}
