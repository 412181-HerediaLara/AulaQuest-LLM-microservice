package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Query;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/** Lo que cada consumidor hace con la decisión del resolver: cortar si la
 * política corta, probar la key del docente, avisar si cayó sin respaldo y
 * salir por la organización (con el tope de respaldo si corresponde). Sin
 * política activa deja todo como estaba. */
public final class PolicyRouting {
  /** Sin key personal ni política: solo la organización. */
  public static final PolicyRouting NONE =
      new PolicyRouting(FunctionAvailabilityResolver.ORGANIZATION_ONLY);

  /** Resolver que decide. */
  private final FunctionAvailabilityResolver availability;

  /** @param availabilityParam resolver que decide */
  public PolicyRouting(FunctionAvailabilityResolver availabilityParam) {
    this.availability = availabilityParam;
  }

  /** @return si hay política y ledger; sin ellos rige el comportamiento de antes */
  public boolean active() {
    return availability.policyContext() != null;
  }

  /** @param query función y fuentes de configuración
   * @return la decisión, o null si no hay política (rige el camino de antes) */
  public Decision decideIfActive(Query query) {
    return active() ? decide(query) : null;
  }

  /** @param query función y fuentes de configuración
   * @return la decisión, ya cortada si la política corta
   * @throws FunctionUnavailableException si la política corta la función */
  public Decision decide(Query query) {
    var decision = availability.decide(query);
    var context = availability.policyContext();
    if (context != null) {
      context.announceCapReached(decision);
    }
    return decision.requireServable();
  }

  /** @param <T> respuesta
   * @param decision decisión del resolver
   * @param use uso de la key personal
   * @param attempt intento con la key del docente
   * @param call llamada con esa key
   * @return la respuesta, o vacío si la decisión no manda la key o no generó */
  public <T> Optional<T> personal(Decision decision, PersonalKeyUse use,
      PersonalKeyAttempt attempt, PersonalKeyAttempt.Call<T> call) {
    if (decision.primary() != Source.PERSONAL) {
      return Optional.empty();
    }
    return attempt.attempt(decision.personalOrNull(), use,
        candidate -> FunctionPolicyContext.underPersonal(
            () -> call.invoke(candidate)));
  }

  /** @param decision decisión del resolver
   * @throws FunctionUnavailableException si la key del docente falló y no
   *     hay respaldo a la organización */
  public void requireFallback(Decision decision) {
    if (decision != null && decision.primary() == Source.PERSONAL
        && decision.secondary() != Source.ORGANIZATION) {
      throw FunctionUnavailableException.teacherKeyFailed();
    }
  }

  /** @param decision decisión del resolver
   * @return si la key del docente puede reemplazarse por la organización
   *     cuando falla (solo con política y respaldo habilitado) */
  public boolean fallsBack(Decision decision) {
    return active() && decision.secondary() == Source.ORGANIZATION;
  }

  /** @param <T> respuesta
   * @param decision decisión del resolver
   * @param call la llamada
   * @param cost costo real de la respuesta
   * @return la respuesta, con el respaldo reservado y ajustado si tiene tope */
  public <T> T organization(Decision decision, Supplier<T> call,
      Function<T, BigDecimal> cost) {
    var context = availability.policyContext();
    return context == null || decision == null ? call.get()
        : context.underOrganization(decision, deploymentOf(decision), call, cost);
  }

  /** @param query función y uso consultados
   * @throws FunctionUnavailableException si la política apaga la función,
   *     aun con key personal */
  public void requireNotOff(Query query) {
    if (active()) {
      var decision = availability.decide(query);
      if (decision.reason() == FunctionAvailabilityResolver.Reason.FUNCTION_OFF) {
        decision.requireServable();
      }
    }
  }

  // Modelo de la organización que sirve: el asignado o el primero de la cadena.
  private static UUID deploymentOf(Decision decision) {
    return decision.organizationConfig()
        .map(FunctionModelConfiguration::modelDeploymentId)
        .or(() -> decision.organizationChain()
            .flatMap(chain -> chain.candidates().stream().findFirst())
            .map(candidate -> candidate.deployment().id()))
        .orElse(null);
  }

  /** @param result respuesta de una llamada ya hecha
   * @return su costo en USD, cero si no se puede calcular */
  public BigDecimal costOf(ModelInvocationResult result) {
    return costOf(result.provider(), result.model(), result.inputTokens(),
        result.outputTokens());
  }

  /** @param provider proveedor
   * @param model modelo
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @return costo de la llamada, cero si no se puede calcular */
  public BigDecimal costOf(String provider, String model, Integer inputTokens,
      Integer outputTokens) {
    var context = availability.policyContext();
    return context == null ? BigDecimal.ZERO : context.costOf(provider, model,
        inputTokens == null ? 0 : inputTokens,
        outputTokens == null ? 0 : outputTokens);
  }
}
