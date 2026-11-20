package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import java.util.function.Supplier;

/** Devuelve la interacción gastada si el turno falla después de cobrarla. */
final class TurnCharge {
  private TurnCharge() { }

  /** @param <T> resultado del turno
   * @param allowance interacciones del alumno
   * @param charged lo que se gastó, o {@code null} si todavía no se gastó nada
   * @param turn lo que corre con la interacción ya gastada
   * @return lo que devuelve el turno; si falla, la interacción vuelve al alumno */
  static <T> T releasingOnFailure(AgentChatAllowance allowance, Slot charged, Supplier<T> turn) {
    try {
      return turn.get();
    } catch (RuntimeException | Error failure) {
      if (charged != null) {
        allowance.release(charged);
      }
      throw failure;
    }
  }
}
