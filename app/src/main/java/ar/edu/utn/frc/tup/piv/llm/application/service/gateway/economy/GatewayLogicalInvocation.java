package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayEconomicPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Une una operación funcional explícita al ledger; no decide reglas comerciales. */
@Component
public final class GatewayLogicalInvocation {
  /** Orquestador canónico. */
  private final GatewayEconomicExecutor executor;
  /** Políticas explícitas; vacío en producción. */
  private final List<GatewayEconomicPolicyPort> policies;
  /** Modo de IA, nunca inferido de la etiqueta de reportes. */
  private final CourseAiModePort modes;
  /** Activación independiente por función. */
  private final GatewayEconomicSettings settings;

  /** @param executorParam ledger canónico
   * @param policiesParam reglas explícitas, sin implementación por defecto
   * @param modesParam modo de la cohorte
   * @param settingsParam flags y funciones */
  public GatewayLogicalInvocation(GatewayEconomicExecutor executorParam, List<GatewayEconomicPolicyPort> policiesParam,
      CourseAiModePort modesParam, GatewayEconomicSettings settingsParam) {
    executor = executorParam;
    policies = List.copyOf(policiesParam);
    modes = modesParam;
    settings = settingsParam;
  }

  /** @param function función consultada
   * @return permite evitar incluso construir contexto en el camino apagado */
  public boolean enabled(ModelFunction function) {
    return settings.enabled(function);
  }

  /** @param <T> respuesta existente del consumidor
   * @param request identidad explícita
   * @param timeout plazo de toda la operación
   * @param body cadena de candidatos existente
   * @return resultado sin cambiar su contrato público */
  public <T> T invoke(LogicalInvocationRequest request, Duration timeout, Supplier<T> body) {
    if (!enabled(request.function())) {
      return body.get();
    }
    long started = System.nanoTime();
    var candidates = policies.stream().map(policy -> policy.resolve(request)).flatMap(java.util.Optional::stream).toList();
    if (candidates.size() != 1 || request.attribution().courseCohortId() == null
        || !modes.modeOf(request.attribution().courseCohortId()).allowsAiSpend()) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    LogicalOperation operation = candidates.getFirst();
    LogicalOperation.Trace trace;
    try {
      trace = new LogicalOperation.Trace(request.actor().requestId(), request.actor().traceparent());
    } catch (IllegalArgumentException invalid) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION, invalid);
    }
    if (!operation.key().equals(request.key()) || operation.function() != request.function()
        || !operation.attribution().equals(request.attribution()) || !operation.trace().equals(trace)) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    var remaining = timeout.minus(Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
    if (remaining.isNegative() || remaining.isZero()) {
      throw new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM);
    }
    return executor.executeOperation(operation, remaining, body);
  }
}
