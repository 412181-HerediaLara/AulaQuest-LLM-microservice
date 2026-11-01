package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponseMapper;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits.CreditResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CreditReadService;
import java.time.Clock;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lectura propia: el alumno nunca llega desde parámetros manipulables. */
@RestController
@RequestMapping("${app.api.private-path}/me/ai-consumption")
public class StudentCreditController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.tutor.interact";

  /** Patrón de identidad humana existente. */
  private final GoldenSetAuthorization identities;
  /** Contrato M2M vigente. */
  private final TutorGatewayAuthorization learners;
  /** Membresía y consultas. */
  private final CreditReadService service;
  /** Whitelist de salida. */
  private final CreditResponseMapper mapper;
  /** Fechas UTC. */
  private final Clock clock;

  /** @param identitiesParam identidad humana
   * @param learnersParam M2M
   * @param serviceParam lectura propia
   * @param mapperParam proyección
   * @param clockParam fechas */
  public StudentCreditController(GoldenSetAuthorization identitiesParam, TutorGatewayAuthorization learnersParam,
      CreditReadService serviceParam, CreditResponseMapper mapperParam, Clock clockParam) {
    identities = identitiesParam;
    learners = learnersParam;
    service = serviceParam;
    mapper = mapperParam;
    clock = clockParam;
  }

  /** @param parameters cohorte y período, nunca alumno
   * @return saldo actual y estadística física */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.my-budget.read",
      legacyRoles = {STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public CreditResponses.StudentSummary summary(@RequestParam Map<String, String> parameters) {
    CallerIdentity actor = actor();
    var request = new CreditRequestParameters(parameters);
    request.validate(false, false);
    var period = request.period(clock, false);
    return mapper.student(service.mine(request.requiredUuid("course_cohort_id"), actor, period), period);
  }

  /** @param parameters vista y cursor propios
   * @return movimientos sin detalles administrativos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.my-budget.read",
      legacyRoles = {STUDENT_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/history")
  public CreditResponses.StudentHistory history(@RequestParam Map<String, String> parameters) {
    CallerIdentity actor = actor();
    var request = new CreditRequestParameters(parameters);
    request.validate(false, true);
    var query = request.history(request.requiredUuid("course_cohort_id"), actor.delegatedUserId(), false, clock);
    return CreditResponseMapper.studentHistory(service.myHistory(query, actor), query);
  }

  private CallerIdentity actor() {
    return identities.isHumanCaller() ? HumanPrincipalSupport.requireUser() : learners.require();
  }
}
