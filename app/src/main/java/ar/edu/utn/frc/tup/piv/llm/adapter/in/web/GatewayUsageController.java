package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayBudgetSnapshotResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayCallRecordResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway.GatewayUsageSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Observabilidad del AI Gateway (EP-02): consumo, latencia, errores y
 * presupuesto por función. Los datos son en memoria (ver {@link
 * GatewayUsageLog}); no expone prompts ni respuestas. */
@RestController
@RequestMapping("${app.api.private-path}/admin/gateway")
public class GatewayUsageController {
  /** Límite máximo de llamadas recientes que puede pedirse en un solo. */
  private static final int MAX_CALLS_LIMIT = 200;

  /** Registro en memoria de consumo/latencia/errores del gateway. */
  private final GatewayUsageLog usageLog;

  /** Presupuesto de llamadas y costo por función del gateway. */
  private final GatewayBudget budget;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** @param usageLogParam registro de uso del gateway.
   * @param budgetParam presupuesto por función.
   * @param authorizationParam resolución de identidad del llamador. */
  public GatewayUsageController(
      GatewayUsageLog usageLogParam, GatewayBudget budgetParam, GoldenSetAuthorization authorizationParam) {
    this.usageLog = usageLogParam;
    this.budget = budgetParam;
    this.authorization = authorizationParam;
  }

  /** Reporta el consumo del gateway agrupado por función, junto al estado de
   * presupuesto de cada una.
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

  /** @param byFunction resumen de consumo agrupado por función del modelo.
   * @param budgets estado de presupuesto (llamadas/costo) por función. */
  public record UsageReport(
      @JsonProperty("by_function") List<GatewayUsageSummaryResponse> byFunction,
      List<GatewayBudgetSnapshotResponse> budgets) { }
}
