package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.util.EnumSet;
import java.util.Set;

/** Transiciones válidas de una operación de inferencia. Solo se cancela lo no
 * despachado y lo incierto (que libera su reserva cuando el llamador lo
 * regenera con otro id); lo incierto se resuelve reconciliando o cancelando,
 * nunca volviendo a enviar.
 * Lo despachado que el proveedor no atendió sin generar vuelve a esperar, y
 * lo que esperó al proveedor más que el plazo de reintento falla. */
public final class InferenceStateMachine {

  private InferenceStateMachine() {
  }

  /** @param current estado actual
   * @param target estado pedido
   * @return si la transición es válida */
  public static boolean allows(InferenceStatus current, InferenceStatus target) {
    return allowed(current).contains(target);
  }

  /** @param current estado actual
   * @param target estado pedido
   * @throws InvalidInferenceTransition si la transición no es válida */
  public static void require(InferenceStatus current, InferenceStatus target) {
    if (!allows(current, target)) {
      throw new InvalidInferenceTransition(current, target);
    }
  }

  private static Set<InferenceStatus> allowed(InferenceStatus current) {
    return switch (current) {
      case ACCEPTED -> EnumSet.of(InferenceStatus.WAITING, InferenceStatus.DISPATCHED, InferenceStatus.CANCELLED,
          InferenceStatus.FAILED);
      case WAITING -> EnumSet.of(InferenceStatus.WAITING, InferenceStatus.DISPATCHED, InferenceStatus.CANCELLED,
          InferenceStatus.FAILED);
      case DISPATCHED -> EnumSet.of(InferenceStatus.WAITING, InferenceStatus.COMPLETED, InferenceStatus.FAILED,
          InferenceStatus.OUTCOME_UNKNOWN);
      case OUTCOME_UNKNOWN -> EnumSet.of(InferenceStatus.COMPLETED, InferenceStatus.FAILED, InferenceStatus.CANCELLED);
      case COMPLETED, FAILED, CANCELLED -> EnumSet.noneOf(InferenceStatus.class);
    };
  }
}
