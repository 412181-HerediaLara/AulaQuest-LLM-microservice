package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.CoursesResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.DomainDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.DomainsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProviderFundsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProviderItemResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.ProvidersResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.SummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.TimeseriesResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.UsersResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeclareFunds;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiProviderFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.UserConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Consumo y costo de IA para el administrador (Fase 1, solo lectura).
 * Solo ADMIN. No expone alumnos, prompts ni respuestas. */
@RestController
@RequestMapping("${app.api.private-path}/admin/consumption")
public class AiConsumptionController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /**
   * Authorization code of these routes.
   */
  private static final String AUTHZ_PERMISSION_LLM_CONSUMPTION_READ = "llm.consumption.read";

  /**
   * Parametro con el primer dia del rango.
   */
  private static final String PARAM_FROM = "from";
  /**
   * Parametro con el ultimo dia del rango.
   */
  private static final String PARAM_TO = "to";
  /**
   * Parametro que incluye los cursos sin IA.
   */
  private static final String PARAM_INCLUDE_NON_AI = "include_non_ai";

  /**
   * Consultas de consumo y costo.
   */
  private final AiConsumptionService service;

  /**
   * Saldo por proveedor y carga de fondos.
   */
  private final AiProviderFundsService funds;

  /**
   * Consumo y dinero por profesor y por alumno.
   */
  private final UserConsumptionService userConsumption;

  /**
   * Exige el rol ADMIN y la identidad que llega por el Gateway.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Reloj que fija el dia de hoy en UTC.
   */
  private final Clock clock;

  /** @param serviceParam consultas de consumo y costo
   * @param fundsParam saldo por proveedor y carga de fondos
   * @param usersParam consumo y dinero por usuario
   * @param authorizationParam validacion del rol ADMIN
   * @param clockParam reloj UTC */
  public AiConsumptionController(
      AiConsumptionService serviceParam,
      AiProviderFundsService fundsParam,
      UserConsumptionService usersParam,
      GoldenSetAuthorization authorizationParam,
      Clock clockParam) {
    this.service = serviceParam;
    this.funds = fundsParam;
    this.userConsumption = usersParam;
    this.authorization = authorizationParam;
    this.clock = clockParam;
  }

  /** @param from primer dia, ISO-8601; no afecta la medicion del mes
   * @param to ultimo dia, ISO-8601; por defecto hoy
   * @param includeNonAi si incluye cursos sin IA; por defecto false
   * @return el consumo del mes en curso frente al techo mensual */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/summary")
  public SummaryResponse summary(
      @RequestParam(name = PARAM_FROM, required = false) String from,
      @RequestParam(name = PARAM_TO, required = false) String to,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    var today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    return SummaryResponse.of(
        filter, service.monthSummary(filter, today), funds.balance(filter.includeNonAi()));
  }

  /** @param parameters rol, filtros, orden y página del informe
   * @return asignado, consumido y restante de cada usuario, sin nombres */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/users")
  public UsersResponse users(@RequestParam Map<String, String> parameters) {
    CallerIdentity actor = authorization.requirePermittedConsumptionActor();
    var query = UserQuery.parse(parameters.get("role"), parameters.get("course_cohort_id"),
        parameters.get(PARAM_INCLUDE_NON_AI), parameters.get("page"), parameters.get("size"))
        .report(parameters.get("sort"), parameters.get("user_id"), false);
    return UsersResponse.of(query, userConsumption.users(query, actor));
  }

  /** @param courseCohortId cohorte opcional
   * @param includeNonAi si incluye consumo sin IA
   * @param page página desde cero
   * @param size filas por página
   * @param sort columna y dirección
   * @return consumo de estudiantes agregado por cohorte, sin identificar alumnos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/courses")
  public CoursesResponse courses(
      @RequestParam(name = "course_cohort_id", required = false) String courseCohortId,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size,
      @RequestParam(name = "sort", required = false) String sort) {
    CallerIdentity actor = authorization.requirePermittedConsumptionActor();
    var query = UserQuery.parse("STUDENT", courseCohortId, includeNonAi, page, size).report(sort, null, true);
    return CoursesResponse.of(query, userConsumption.users(query, actor).page());
  }

  /** Saldo de cada proveedor con su uso y el gasto de sus keys en el período.
   * @param from primer dia del gasto, ISO-8601; por defecto el inicio del mes
   * @param to ultimo dia del gasto, ISO-8601; por defecto hoy
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el saldo de cada proveedor con uso y gasto de sus keys */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/providers")
  public ProvidersResponse providers(
      @RequestParam(name = PARAM_FROM, required = false) String from,
      @RequestParam(name = PARAM_TO, required = false) String to,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    return ProvidersResponse.of(filter, funds.providersInPeriod(filter));
  }

  /** Declara el total aportado vigente de un proveedor. Repetir el pedido con
   * la misma Idempotency-Key y el mismo cuerpo no duplica la carga.
   * @param providerKey proveedor, por ejemplo {@code groq}
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param body monto vigente y motivo
   * @return el saldo del proveedor tras la carga */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.consumption.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {"llm.consumption.write", BACK_OFFICE_SCOPE})
  @PutMapping("/providers/{provider_key}/funds")
  public ProviderItemResponse declareFunds(
      @PathVariable("provider_key") String providerKey,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestBody ProviderFundsRequest body) {
    CallerIdentity actor = authorization.requirePermittedConsumptionActor();
    var command =
        new DeclareFunds(providerKey, body.amountUsd(), body.reason(), parseKey(idempotencyKey), actor);
    return ProviderItemResponse.from(funds.declareFunds(command));
  }

  private static UUID parseKey(String text) {
    try {
      return UUID.fromString(text == null ? "" : text.trim());
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          "Idempotency-Key", "Idempotency-Key es obligatoria y debe ser un UUID", exception);
    }
  }

  /** @param from primer dia, ISO-8601; por defecto el inicio del mes
   * @param to ultimo dia, ISO-8601; por defecto hoy
   * @param includeNonAi si incluye cursos sin IA; por defecto false
   * @return el consumo por dominio, del que mas cuesta al que menos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/domains")
  public DomainsResponse domains(
      @RequestParam(name = PARAM_FROM, required = false) String from,
      @RequestParam(name = PARAM_TO, required = false) String to,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    return DomainsResponse.of(filter, service.domains(filter));
  }

  /** @param granularity day, week o month; obligatoria
   * @param domain dominio de la lista cerrada, o nulo para el total
   * @param from primer dia, ISO-8601; por defecto el inicio del mes
   * @param to ultimo dia, ISO-8601; por defecto hoy
   * @param includeNonAi si incluye cursos sin IA; por defecto false
   * @return la evolucion del consumo, con todos los periodos del rango */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/timeseries")
  public TimeseriesResponse timeseries(
      @RequestParam(name = "granularity", required = false) String granularity,
      @RequestParam(name = "domain", required = false) String domain,
      @RequestParam(name = PARAM_FROM, required = false) String from,
      @RequestParam(name = PARAM_TO, required = false) String to,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    var query =
        new TimeseriesQuery(filter, Granularity.parse(granularity), service.optionalDomain(domain));
    var today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    return TimeseriesResponse.of(query, service.timeseries(query, today));
  }

  /** @param domain dominio de la lista cerrada
   * @param from primer dia, ISO-8601; por defecto el inicio del mes
   * @param to ultimo dia, ISO-8601; por defecto hoy
   * @param includeNonAi si incluye cursos sin IA; por defecto false
   * @return el detalle del dominio, con su latencia y sus modelos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/domains/{domain}")
  public DomainDetailResponse domain(
      @PathVariable("domain") String domain,
      @RequestParam(name = PARAM_FROM, required = false) String from,
      @RequestParam(name = PARAM_TO, required = false) String to,
      @RequestParam(name = PARAM_INCLUDE_NON_AI, required = false) String includeNonAi) {
    authorization.requirePermittedConsumptionActor();
    var filter = ConsumptionFilter.parse(from, to, includeNonAi, clock);
    return DomainDetailResponse.of(filter, service.domain(filter, domain));
  }
}
