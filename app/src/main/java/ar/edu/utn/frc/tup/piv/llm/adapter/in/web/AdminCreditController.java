package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CourseCreditResponseMapper;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CourseCreditResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponseMapper;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseCreditReadService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CreditReadService;
import java.time.Clock;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Transparencia ADMIN aditiva sin ampliar permisos históricos. */
@RestController
@RequestMapping("${app.api.private-path}/admin/consumption")
public class AdminCreditController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_CONSUMPTION_READ = "llm.consumption.read";
  /** Mismo guard administrativo que consumo existente. */
  private final GoldenSetAuthorization authorization;
  /** Consulta con auditoría fail-closed. */
  private final CreditReadService service;
  /** Política y proyección compartidas. */
  private final CreditResponseMapper mapper;
  /** Períodos UTC. */
  private final Clock clock;
  /** Resumen agregado con las reglas de una cohorte. */
  private final CourseCreditReadService aggregates;
  /** Misma forma que el resumen de una cohorte. */
  private final CourseCreditResponseMapper aggregateMapper;

  /** @param authorizationParam guard vigente
   * @param serviceParam consultas
   * @param mapperParam mapper por audiencia
   * @param clockParam reloj
   * @param aggregatesParam resumen agregado auditado
   * @param aggregateMapperParam proyección del resumen agregado */
  public AdminCreditController(GoldenSetAuthorization authorizationParam, CreditReadService serviceParam,
      CreditResponseMapper mapperParam, Clock clockParam, CourseCreditReadService aggregatesParam,
      CourseCreditResponseMapper aggregateMapperParam) {
    authorization = authorizationParam;
    service = serviceParam;
    mapper = mapperParam;
    clock = clockParam;
    aggregates = aggregatesParam;
    aggregateMapper = aggregateMapperParam;
  }

  /** @return fórmula y política inmutable */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/credit-policy")
  public CreditResponses.AdminPolicy policy() {
    var actor = authorization.requirePermittedConsumptionActor();
    service.auditAdministrativePolicy(actor);
    return CreditResponseMapper.administrativePolicy();
  }

  /** @param parameters cuenta explícita, no listado global de personas
   * @return saldo respaldado por USD */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/credits")
  public CreditResponses.AdminSummary summary(@RequestParam Map<String, String> parameters) {
    var actor = authorization.requirePermittedConsumptionActor();
    var request = new CreditRequestParameters(parameters);
    request.validate(true, false);
    var account = new CreditReadModel.Account(request.requiredUuid("course_cohort_id"), request.requiredUuid("student_id"));
    var period = request.period(clock, false);
    return mapper.administrative(service.administrative(account, period, actor), period);
  }

  /** @param parameters período y agrupación, como el resumen de una cohorte
   * @return saldos de todas las cohortes y actividad física de toda la plataforma */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/credits/platform")
  public CourseCreditResponses.PlatformSummary platform(@RequestParam Map<String, String> parameters) {
    var actor = authorization.requirePermittedConsumptionActor();
    var query = new CreditRequestParameters(parameters).platform(clock);
    return aggregateMapper.platform(aggregates.platformSummary(query, actor), query);
  }

  /** @param parameters cuenta, vista y filtros financieros
   * @return historial auditado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/credits/history")
  public CreditResponses.AdminHistory history(@RequestParam Map<String, String> parameters) {
    var actor = authorization.requirePermittedConsumptionActor();
    var request = new CreditRequestParameters(parameters);
    request.validate(true, true);
    var query = request.history(request.requiredUuid("course_cohort_id"), request.requiredUuid("student_id"), true, clock);
    return CreditResponseMapper.administrativeHistory(service.administrativeHistory(query, actor), query);
  }

  /** @param parameters período y filtros públicos, no columnas
   * @return intentos persistidos auditados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CONSUMPTION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_CONSUMPTION_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/calls")
  public CreditResponses.CallPage calls(@RequestParam Map<String, String> parameters) {
    var actor = authorization.requirePermittedConsumptionActor();
    var query = new CreditRequestParameters(parameters).calls(clock);
    return CreditResponseMapper.calls(service.administrativeCalls(query, actor));
  }
}
