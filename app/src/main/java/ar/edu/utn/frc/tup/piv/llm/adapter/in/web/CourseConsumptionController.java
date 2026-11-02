package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseConsumptionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseConsumptionParameters;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseStudentUsageParameters;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseStudentUsageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.DomainsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.TimeseriesResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lectura de cohorte para ADMIN o su docente, sin ampliar rutas globales. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{course_cohort_id}/ai-consumption")
public class CourseConsumptionController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_BUDGET_READ = "llm.budget.read";
  /** Nombre estable de la identidad de cohorte en ruta y errores. */
  private static final String COURSE = "course_cohort_id";
  /** Consultas auditadas. */
  private final CourseConsumptionService service;
  /** Permisos de cohorte, sin bypass de generación. */
  private final CourseAuthorization courses;
  /** Camino M2M existente. */
  private final GoldenSetAuthorization authorization;
  /** Defaults temporales UTC. */
  private final Clock clock;

  /** @param serviceParam consultas
   * @param coursesParam pertenencia
   * @param authorizationParam identidad
   * @param clockParam reloj */
  public CourseConsumptionController(CourseConsumptionService serviceParam, CourseAuthorization coursesParam,
      GoldenSetAuthorization authorizationParam, Clock clockParam) {
    service = serviceParam;
    courses = coursesParam;
    authorization = authorizationParam;
    clock = clockParam;
  }

  /** @param course cohorte
   * @param parameters filtros temporales, modo, proveedor y dominio
   * @return resumen sin fondos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping
  public CourseConsumptionResponse summary(@PathVariable(COURSE) String course,
      @ModelAttribute CourseConsumptionParameters parameters) {
    var scope = scope(course, parameters);
    return CourseConsumptionResponse.from(scope.query(), service.summary(scope.query(), scope.actor()));
  }

  /** @param course cohorte
   * @param parameters filtros temporales, modo, proveedor y dominio
   * @return agrupación por dominio */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/domains")
  public DomainsResponse domains(@PathVariable(COURSE) String course,
      @ModelAttribute CourseConsumptionParameters parameters) {
    var scope = scope(course, parameters);
    return DomainsResponse.of(scope.query().filter(), service.domains(scope.query(), scope.actor()));
  }

  /** @param course cohorte
   * @param parameters filtros temporales, modo, proveedor y dominio
   * @param granularity day, week o month
   * @return serie UTC acotada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/timeseries")
  public TimeseriesResponse timeseries(@PathVariable(COURSE) String course,
      @ModelAttribute CourseConsumptionParameters parameters,
      @RequestParam(required = false) String granularity) {
    var scope = scope(course, parameters);
    var grouping = Granularity.parse(granularity);
    var query = scope.query();
    return TimeseriesResponse.of(new TimeseriesQuery(query.filter(), grouping, query.domain()),
        service.timeseries(query, grouping, scope.actor()));
  }

  /** @param course cohorte
   * @param parameters período, modo y página
   * @return alumnos con uso del tutor, solo UUID */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/students")
  public CourseStudentUsageResponse students(@PathVariable(COURSE) String course,
      @ModelAttribute CourseStudentUsageParameters parameters) {
    var scope = authorize(course);
    var filter = ConsumptionFilter.parse(parameters.from(), parameters.to(), parameters.includeNonAi(), clock);
    var query = CourseStudentUsageQuery.parse(scope.course(), filter, parameters.page(), parameters.size());
    return CourseStudentUsageResponse.of(query, service.students(query, scope.actor()), Instant.now(clock));
  }

  private AuthorizedQuery scope(String text, CourseConsumptionParameters parameters) {
    var scope = authorize(text);
    var filter = ConsumptionFilter.parse(parameters.from(), parameters.to(), parameters.includeNonAi(), clock);
    return new AuthorizedQuery(new CourseConsumptionQuery(scope.course(), filter,
        parameters.provider(), CourseConsumptionQuery.parseDomain(parameters.domain())), scope.actor());
  }

  private AuthorizedCourse authorize(String text) {
    UUID course;
    try {
      course = UUID.fromString(text);
    } catch (IllegalArgumentException failure) {
      throw new InvalidConsumptionParameterException(COURSE, "course_cohort_id debe ser UUID", failure);
    }
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseTeacher(course, actor);
    return new AuthorizedCourse(course, actor);
  }

  /** Cohorte ya autorizada para el actor.
   * @param course cohorte
   * @param actor identidad confiable ya autorizada */
  private record AuthorizedCourse(UUID course, CallerIdentity actor) { }

  /** Alcance ya autorizado; no toma el actor de los parámetros del frontend.
   * @param query filtros acotados a la cohorte
   * @param actor identidad confiable ya autorizada */
  private record AuthorizedQuery(CourseConsumptionQuery query, CallerIdentity actor) { }
}
