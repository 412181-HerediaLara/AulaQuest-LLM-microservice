package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.slf4j.MDC;

/** Reutiliza la admisión canónica sin añadir otra cuenta ni otra reserva. */
@Component
public final class MultidomainBudgetGate {
  /** Activación por recorrido. */
  private final MultidomainBudgetSettings settings;
  /** Mismo orquestador utilizado por Tutor. */
  private final IndividualBudgetInvocation individual;

  /** @param settingsParam selección explícita
   * @param individualParam admisión existente */
  public MultidomainBudgetGate(MultidomainBudgetSettings settingsParam, IndividualBudgetInvocation individualParam) {
    settings = settingsParam;
    individual = individualParam;
  }

  /** Un recorrido fuera de la selección conserva el comportamiento V1, salvo
   * en una cohorte MANAGED: ahí también pasa por la admisión canónica, que
   * cobra o rechaza, nunca despacha sin débito.
   * @param flow recorrido
   * @param cohort cohorte autenticada
   * @return si requiere protección monetaria */
  public boolean enforces(Flow flow, UUID cohort) {
    return settings.flows().contains(flow) ? individual.enforces(cohort) : individual.managed(cohort);
  }

  /** @param timeout plazo lógico
   * @param stages etapas con posibles despachos */
  public record Plan(Duration timeout, List<ModelFunction> stages) { }

  /** @param <T> respuesta funcional
   * @param flow recorrido
   * @param request identidad ya verificada
   * @param plan plazo y etapas
   * @param body operación completa
   * @return respuesta sin absorber errores financieros */
  public <T> T invoke(Flow flow, LogicalInvocationRequest request, Plan plan, Supplier<T> body) {
    if (!enforces(flow, request.attribution().courseCohortId())) {
      return body.get();
    }
    var previous = MDC.getCopyOfContextMap();
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, request.actor().requestId());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, request.actor().traceparent());
    try {
      return individual.invokeMultidomain(request, plan.timeout(), plan.stages(),
          () -> AiCallScope.with(request.attribution(), body));
    } finally {
      if (previous == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(previous);
      }
    }
  }
}
