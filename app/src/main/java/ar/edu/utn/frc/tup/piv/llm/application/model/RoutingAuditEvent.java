package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.List;
import java.util.UUID;

/** Historia segura de una operación TUTOR terminada.
 * @param operationId identificador técnico
 * @param actor identidad y correlación existentes
 * @param summary resultado final y duración
 * @param attempts candidatos examinados en orden */
public record RoutingAuditEvent(
    UUID operationId, CallerIdentity actor, Summary summary, List<Attempt> attempts) {

  /** Copia defensiva del recorrido. */
  public RoutingAuditEvent {
    attempts = List.copyOf(attempts);
  }

  /** @param function función invocada
   * @param outcome resultado final
   * @param finalDeploymentId deployment que respondió
   * @param durationMs duración total
   * @param returnToPrimary retorno comprobado por probe real */
  public record Summary(ModelFunction function, Outcome outcome, UUID finalDeploymentId,
      long durationMs, boolean returnToPrimary) { }

  /** Estado terminal de la operación. */
  public enum Outcome { SUCCESS, EXHAUSTED, STOPPED }

  /** Estado de un candidato examinado. */
  public enum Result { SUCCESS, FAILED, SKIPPED }

  /** @param priority posición en la cadena
   * @param deploymentId deployment del candidato
   * @param providerKey proveedor instalado
   * @param model modelo configurado */
  public record Target(int priority, UUID deploymentId, String providerKey, String model) { }

  /** @param signal señal normalizada
   * @param failureCategory categoría solo si hubo inferencia y fallo
   * @param decision decisión STOP/NEXT */
  public record Failure(Signal signal, ProviderFailureCategory failureCategory, Action decision) { }

  /** @param target candidato examinado
   * @param result resultado del candidato
   * @param durationMs duración observada
   * @param failure hechos normalizados, si existen */
  public record Attempt(Target target, Result result, long durationMs, Failure failure) { }
}
