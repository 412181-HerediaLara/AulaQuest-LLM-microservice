package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.util.Objects;
import java.util.UUID;

/** Identidad funcional sin prompts, secretos ni pagador inferido.
 * @param function función solicitada
 * @param actor identidad ya autenticada
 * @param attribution origen de la invocación
 * @param key clave y huella estables del consumidor */
public record LogicalInvocationRequest(ModelFunction function, CallerIdentity actor,
    AiCallAttribution attribution, LogicalOperation.Key key) {
  /** Exige identidad completa antes de consultar una política habilitada. */
  public LogicalInvocationRequest {
    Objects.requireNonNull(function, "function");
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(attribution, "attribution");
    Objects.requireNonNull(key, "key");
    if (!Objects.equals(actor.serviceId(), key.caller())) {
      throw new IllegalArgumentException("El llamador económico debe ser el autenticado");
    }
  }

  /** @param actorParam identidad autenticada
   * @param attributionParam cohorte y alumno del pedido validado
   * @param keyParam idempotencia original
   * @param fingerprint huella original
   * @return identidad de la llamada principal, no del clasificador */
  public static LogicalInvocationRequest tutor(CallerIdentity actorParam, AiCallAttribution attributionParam,
      UUID keyParam, String fingerprint) {
    try {
      return new LogicalInvocationRequest(ModelFunction.TUTOR, actorParam, attributionParam,
          new LogicalOperation.Key(actorParam.serviceId(), "tutor.model-invocation", keyParam, fingerprint));
    } catch (IllegalArgumentException | NullPointerException invalid) {
      throw new ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure(
          ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason.MISSING_CONFIGURATION, invalid);
    }
  }
}
