package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayBudgetSnapshotResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayCallRecordResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayUsageSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Observabilidad del AI Gateway (EP-02): consumo, latencia, errores y
 * presupuesto por función. Los datos son en memoria (ver {@link
 * GatewayUsageLog}); no expone prompts ni respuestas. */
@RestController
@RequestMapping("${app.api.private-path}/admin/gateway")
public class GatewayUsageController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Maximum integer digits accepted for the daily budget cost. */
  private static final int COST_INTEGER_DIGITS = 12;
  /** Maximum fractional digits accepted for the daily budget cost. */
  private static final int COST_FRACTION_DIGITS = 6;
  /** Límite máximo de llamadas recientes que puede pedirse en un solo. */
  private static final int MAX_CALLS_LIMIT = 200;
  /** Maximum length of the reason recorded for a policy update. */
  private static final int MAX_AUDIT_REASON_LENGTH = 500;

  /** Registro en memoria de consumo/latencia/errores del gateway. */
  private final GatewayUsageLog usageLog;

  /** Presupuesto de llamadas y costo por función del gateway. */
  private final GatewayBudget budget;

  /** Repository for versioned gateway policies. */
  private final GatewayBudgetPort budgetRepository;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;
  /** @param usageLogParam registro de uso del gateway.
   * @param budgetParam presupuesto por función.
   * @param authorizationParam resolución de identidad del llamador.
   * @param budgetRepositoryParam versioned budget policy repository. */
  @Autowired
  public GatewayUsageController(
      GatewayUsageLog usageLogParam, GatewayBudget budgetParam, GoldenSetAuthorization authorizationParam,
      GatewayBudgetPort budgetRepositoryParam) {
    this.usageLog = usageLogParam;
    this.budget = budgetParam;
    this.authorization = authorizationParam;
    this.budgetRepository = budgetRepositoryParam;
  }

  /** Compatibility constructor for focused usage report tests.
   * @param usageLogParam usage log
   * @param budgetParam in-memory budget snapshot
   * @param authorizationParam caller authorization */
  GatewayUsageController(GatewayUsageLog usageLogParam, GatewayBudget budgetParam,
      GoldenSetAuthorization authorizationParam) {
    this(usageLogParam, budgetParam, authorizationParam, null);
  }

  /** Reporta el consumo del gateway agrupado por función, junto al estado de
   * presupuesto de cada una. Ruta de servicio: scope estándar, sin permiso
   * de persona.
   * @return resumen de uso y presupuesto por función. */
  @GetMapping("/usage")
  public UsageReport usage() {
    authorization.require();
    return new UsageReport(
        usageLog.summary().stream().map(GatewayUsageSummaryResponse::from).toList(),
        Arrays.stream(ModelFunction.values())
            .map(budget::snapshot)
            .map(GatewayBudgetSnapshotResponse::from)
            .toList());
  }

  /** Lista las últimas llamadas registradas al gateway.
   * @param limit cantidad de llamadas a devolver (se acota entre 1 y
   *     {@value #MAX_CALLS_LIMIT})
   * @return las últimas llamadas registradas, más recientes primero. */
  @GetMapping("/calls")
  public List<GatewayCallRecordResponse> calls(
      @RequestParam(defaultValue = "50") int limit) {
    authorization.require();
    return GatewayCallRecordResponse.from(usageLog.recent(Math.min(Math.max(limit, 1), MAX_CALLS_LIMIT)));
  }

  /** Lista el historial versionado de límites diarios del evaluador y del tutor.
   * @return policy history, newest version first */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.consumption.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/budget-policies")
  public List<BudgetPolicyResponse> policies() {
    authorization.requireHumanAdmin();
    return budgetRepository.listPolicies().stream().map(BudgetPolicyResponse::from).toList();
  }

  /** Crea una nueva versión de política diaria con auditoría del administrador.
   * @param functionKey function whose budget is being changed
   * @param request new limits and required reason
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   * @return newly effective policy version */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.consumption.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/budget-policies/{functionKey}")
  public BudgetPolicyResponse updatePolicy(@PathVariable String functionKey,
      @Valid @RequestBody UpdateBudgetPolicyRequest request,
      @RequestHeader("X-Request-Id") String requestId,
      @RequestHeader("traceparent") String traceparent) {
    var actor = authorization.requireHumanAdmin();
    if (actor.delegatedUserId() == null) {
      throw LlmErrorCode.UNAUTHENTICATED.exception("Identidad ADMIN requerida");
    }
    try {
      var limits = new GatewayBudgetPort.BudgetPolicyLimits(request.maxCalls(), request.maxTokens(),
          request.maxCostUsd());
      var audit = new GatewayBudgetPort.BudgetPolicyChangeAudit(actor.delegatedUserId(), request.reason());
      var change = new GatewayBudgetPort.BudgetPolicyChange(functionKey, limits, audit,
          new GatewayBudgetPort.BudgetPolicyTrace(requestId, traceparent));
      return BudgetPolicyResponse.from(budgetRepository.savePolicy(change));
    } catch (IllegalArgumentException invalid) {
      throw new CodedException(
          LlmErrorCode.VALIDATION_ERROR.code(),
          "Política de cuota inválida",
          Map.of(),
          List.of(),
          invalid)
          .withHttpStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
    }
  }

  /** Request de reemplazo versionado de cuota.
   * @param maxCalls allowed calls per UTC day
   * @param maxTokens allowed tokens per UTC day
   * @param maxCostUsd allowed cost in USD per UTC day
   * @param reason required administrator audit reason */
  public record UpdateBudgetPolicyRequest(
      @JsonProperty("max_calls") @NotNull @PositiveOrZero Long maxCalls,
      @JsonProperty("max_tokens") @NotNull @PositiveOrZero Long maxTokens,
      @JsonProperty("max_cost_usd") @NotNull @PositiveOrZero
      @Digits(integer = COST_INTEGER_DIGITS, fraction = COST_FRACTION_DIGITS)
      BigDecimal maxCostUsd,
      @NotBlank @Size(max = MAX_AUDIT_REASON_LENGTH) String reason) { }

  /** @param maxCalls daily call cap
   * @param maxTokens daily token cap
   * @param maxCostUsd daily cost cap */
  public record GatewayBudgetLimitsResponse(
      @JsonProperty("max_calls") long maxCalls,
      @JsonProperty("max_tokens") long maxTokens,
      @JsonProperty("max_cost_usd") BigDecimal maxCostUsd) { }

  /** @param effectiveFrom version start
   * @param effectiveTo version end */
  public record GatewayBudgetDatesResponse(
      @JsonProperty("effective_from") Instant effectiveFrom,
      @JsonProperty("effective_to") Instant effectiveTo) { }

  /** @param changedByUserId ADMIN actor
   * @param reason recorded change reason */
  public record GatewayBudgetAuditResponse(
      @JsonProperty("changed_by_user_id") UUID changedByUserId,
      String reason) { }

  /** @param policyId version ID
   * @param functionKey limited function
   * @param periodKind period
   * @param limits daily caps
   * @param dates effective range
   * @param audit actor and reason */
  public record BudgetPolicyResponse(
      @JsonProperty("policy_id") UUID policyId,
      @JsonProperty("function_key") String functionKey,
      @JsonProperty("period_kind") String periodKind,
      @JsonUnwrapped GatewayBudgetLimitsResponse limits,
      @JsonUnwrapped GatewayBudgetDatesResponse dates,
      @JsonUnwrapped GatewayBudgetAuditResponse audit) {
    static BudgetPolicyResponse from(GatewayBudgetPort.BudgetPolicyVersion policy) {
      return new BudgetPolicyResponse(policy.policyId(), policy.functionKey(), policy.periodKind(),
          new GatewayBudgetLimitsResponse(policy.limits().maxCalls(), policy.limits().maxTokens(),
              policy.limits().maxCostUsd()),
          new GatewayBudgetDatesResponse(policy.dates().effectiveFrom(), policy.dates().effectiveTo()),
          new GatewayBudgetAuditResponse(policy.audit().changedByUserId(), policy.audit().reason()));
    }
  }

  /** @param byFunction resumen de consumo agrupado por función del modelo.
   * @param budgets estado de presupuesto (llamadas/costo) por función. */
  public record UsageReport(
      @JsonProperty("by_function") List<GatewayUsageSummaryResponse> byFunction,
      List<GatewayBudgetSnapshotResponse> budgets) { }
}
