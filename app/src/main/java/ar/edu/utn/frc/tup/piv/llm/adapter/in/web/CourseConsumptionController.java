package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CourseConsumptionResponse;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN o docente real de la cohorte. No amplía /admin/consumption ni la vista global por usuario. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{course_cohort_id}/ai-consumption")
public final class CourseConsumptionController {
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
   * @param from fecha inicial
   * @param to fecha final
   * @param includeNonAi incluye registros cuyo snapshot IA es false
   * @param provider protocolo opcional
   * @param domain dominio opcional
   * @return resumen sin fondos */
  @GetMapping
  public CourseConsumptionResponse summary(@PathVariable("course_cohort_id") String course,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to,
      @RequestParam(name = "include_non_ai", required = false) String includeNonAi,
      @RequestParam(required = false) String provider, @RequestParam(required = false) String domain) {
    var scope = scope(course, from, to, includeNonAi, provider, domain);
    return CourseConsumptionResponse.from(scope.query(), service.summary(scope.query(), scope.actor()));
  }

  /** @param course cohorte
   * @param from fecha inicial
   * @param to fecha final
   * @param includeNonAi incluye modo sin IA
   * @param provider protocolo opcional
   * @param domain dominio opcional
   * @return agrupación por dominio */
  @GetMapping("/domains")
  public DomainsResponse domains(@PathVariable("course_cohort_id") String course,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to,
      @RequestParam(name = "include_non_ai", required = false) String includeNonAi,
      @RequestParam(required = false) String provider, @RequestParam(required = false) String domain) {
    var scope = scope(course, from, to, includeNonAi, provider, domain);
    return DomainsResponse.of(scope.query().filter(), service.domains(scope.query(), scope.actor()));
  }

  /** @param course cohorte
   * @param from fecha inicial
   * @param to fecha final
   * @param includeNonAi incluye modo sin IA
   * @param provider protocolo opcional
   * @param domain dominio opcional
   * @param granularity day, week o month
   * @return serie UTC acotada */
  @GetMapping("/timeseries")
  public TimeseriesResponse timeseries(@PathVariable("course_cohort_id") String course,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to,
      @RequestParam(name = "include_non_ai", required = false) String includeNonAi,
      @RequestParam(required = false) String provider, @RequestParam(required = false) String domain,
      @RequestParam(required = false) String granularity) {
    var scope = scope(course, from, to, includeNonAi, provider, domain);
    var grouping = Granularity.parse(granularity);
    var query = scope.query();
    return TimeseriesResponse.of(new TimeseriesQuery(query.filter(), grouping, query.domain()),
        service.timeseries(query, grouping, scope.actor()));
  }

  private AuthorizedQuery scope(String text, String from, String to, String nonAi, String provider, String domain) {
    UUID course;
    try {
      course = UUID.fromString(text);
    } catch (IllegalArgumentException failure) {
      throw new InvalidConsumptionParameterException("course_cohort_id", "course_cohort_id debe ser UUID", failure);
    }
    CallerIdentity actor = courses.requireCourseManager(course, authorization::require);
    return new AuthorizedQuery(new CourseConsumptionQuery(course, ConsumptionFilter.parse(from, to, nonAi, clock),
        provider, CourseConsumptionQuery.parseDomain(domain)), actor);
  }

  /** Alcance ya autorizado; no toma el actor de los parámetros del frontend. */
  private record AuthorizedQuery(CourseConsumptionQuery query, CallerIdentity actor) { }
}
