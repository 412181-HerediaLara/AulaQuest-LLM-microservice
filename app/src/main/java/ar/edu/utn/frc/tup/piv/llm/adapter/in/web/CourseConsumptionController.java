package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseConsumptionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseConsumptionParameters;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.DomainsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.TimeseriesResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import java.time.Clock;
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
public final class CourseConsumptionController {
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
  @GetMapping
  public CourseConsumptionResponse summary(@PathVariable(COURSE) String course,
      @ModelAttribute CourseConsumptionParameters parameters) {
    var scope = scope(course, parameters);
    return CourseConsumptionResponse.from(scope.query(), service.summary(scope.query(), scope.actor()));
  }

  /** @param course cohorte
   * @param parameters filtros temporales, modo, proveedor y dominio
   * @return agrupación por dominio */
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

  private AuthorizedQuery scope(String text, CourseConsumptionParameters parameters) {
    UUID course;
    try {
      course = UUID.fromString(text);
    } catch (IllegalArgumentException failure) {
      throw new InvalidConsumptionParameterException(COURSE, "course_cohort_id debe ser UUID", failure);
    }
    CallerIdentity actor = authorization.requireHumanTeacherOrService();
    courses.requireCourseTeacher(course, actor);
    var filter = ConsumptionFilter.parse(parameters.from(), parameters.to(), parameters.includeNonAi(), clock);
    return new AuthorizedQuery(new CourseConsumptionQuery(course, filter,
        parameters.provider(), CourseConsumptionQuery.parseDomain(parameters.domain())), actor);
  }

  /** Alcance ya autorizado; no toma el actor de los parámetros del frontend.
   * @param query filtros acotados a la cohorte
   * @param actor identidad confiable ya autorizada */
  private record AuthorizedQuery(CourseConsumptionQuery query, CallerIdentity actor) { }
}
