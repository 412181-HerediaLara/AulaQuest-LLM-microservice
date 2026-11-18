package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.nio.charset.StandardCharsets;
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
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION, invalid);
    }
  }

  /** @param functionParam physical function serving the step (TUTOR or CODE_AGENT)
   * @param actorParam authenticated service
   * @param attributionParam verified course and student
   * @param keyParam Idempotency-Key of the step
   * @param fingerprint canonical request fingerprint
   * @return the assistant step operation, never a reused tutor operation */
  public static LogicalInvocationRequest assistant(ModelFunction functionParam, CallerIdentity actorParam,
      AiCallAttribution attributionParam, UUID keyParam, String fingerprint) {
    return assistance(functionParam, "assistant.step", actorParam, attributionParam, keyParam, fingerprint);
  }

  /** @param actorParam servicio autenticado
   * @param attributionParam alumno y cohorte verificados
   * @param keyParam clave HTTP original
   * @param fingerprint huella canónica
   * @return operación RAG, nunca una operación Tutor reutilizada */
  public static LogicalInvocationRequest rag(CallerIdentity actorParam, AiCallAttribution attributionParam,
      UUID keyParam, String fingerprint) {
    return assistance(ModelFunction.TUTOR, "rag.chat", actorParam, attributionParam, keyParam, fingerprint);
  }

  /** @param actorParam servicio autenticado
   * @param attributionParam alumno y cohorte verificados
   * @param messageId identidad del mensaje, no identidad del alumno
   * @param fingerprint huella canónica completa
   * @return operación estable independiente del formato del message_id */
  public static LogicalInvocationRequest agent(CallerIdentity actorParam, AiCallAttribution attributionParam,
      String messageId, String fingerprint) {
    if (messageId == null || messageId.isBlank()) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    UUID key = UUID.nameUUIDFromBytes(("agent.mention:" + actorParam.serviceId() + ":" + messageId)
        .getBytes(StandardCharsets.UTF_8));
    return assistance(ModelFunction.AGENT, "agent.mention", actorParam, attributionParam, key, fingerprint);
  }

  /** @param actorParam alumno autenticado
   * @param attributionParam alumno y cohorte verificados
   * @param keyParam Idempotency-Key del turno
   * @param fingerprint huella canónica del turno
   * @return operación del chat del agente, nunca una mención reutilizada */
  public static LogicalInvocationRequest agentChat(CallerIdentity actorParam, AiCallAttribution attributionParam,
      UUID keyParam, String fingerprint) {
    return assistance(ModelFunction.AGENT, "agent.chat", actorParam, attributionParam, keyParam, fingerprint);
  }

  private static LogicalInvocationRequest assistance(ModelFunction functionParam, String namespace,
      CallerIdentity actorParam, AiCallAttribution attributionParam, UUID keyParam, String fingerprint) {
    try {
      return new LogicalInvocationRequest(functionParam, actorParam, attributionParam,
          new LogicalOperation.Key(actorParam.serviceId(), namespace, keyParam, fingerprint));
    } catch (IllegalArgumentException | NullPointerException invalid) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION, invalid);
    }
  }
}
